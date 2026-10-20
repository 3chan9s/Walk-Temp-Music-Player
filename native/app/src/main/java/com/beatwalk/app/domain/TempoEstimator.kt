package com.beatwalk.app.domain

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class TempoEstimate(val bpm: Float, /** ピークの際立ち度合い。大きいほど拍がはっきりしている */ val confidence: Float)

/**
 * 楽曲音声（PCM）からテンポ（BPM）を推定する。Web 版 BpmAnalyzer.ts（自己相関）の改良版。
 *
 * 1. 約 11 kHz にダウンサンプル
 * 2. 短時間 FFT の対数振幅スペクトルからスペクトルフラックス（音の立ち上がり強度）を算出
 * 3. 立ち上がり強度列の自己相関から周期を求める（60〜200 BPM の範囲）
 * 4. 130 BPM 付近（J-POP に多いテンポ）を中心とした事前分布で重み付けし、半分/倍テンポの誤検出を抑える
 *
 * Android 依存なし（JVM ユニットテスト可能）。
 */
class TempoEstimator(
    private val minBpm: Double = 60.0,
    private val maxBpm: Double = 200.0,
    private val priorCenterBpm: Double = 130.0,
    /** 事前分布の広さ（オクターブ単位） */
    private val priorOctaves: Double = 1.0,
    private val minConfidence: Float = 1.15f,
) {
    fun estimate(samples: FloatArray, sampleRate: Int): TempoEstimate? {
        if (samples.isEmpty() || sampleRate <= 0) return null
        val factor = max(1, (sampleRate / TARGET_RATE.toDouble()).roundToInt())
        val rate = sampleRate.toDouble() / factor
        val mono = downsample(samples, factor)
        if (mono.size < WINDOW * 8) return null

        val onset = spectralFlux(mono) ?: return null
        val fps = rate / HOP
        return autocorrelationTempo(onset, fps)
    }

    private fun downsample(x: FloatArray, factor: Int): FloatArray {
        if (factor == 1) return x
        val out = FloatArray(x.size / factor)
        for (i in out.indices) {
            var sum = 0f
            val base = i * factor
            for (j in 0 until factor) sum += x[base + j]
            out[i] = sum / factor
        }
        return out
    }

    /** 対数振幅スペクトルの正の差分の合計（フレームごと） */
    /** 立ち上がりがほとんどない（持続音・無音）場合は null */
    private fun spectralFlux(x: FloatArray): DoubleArray? {
        val frames = (x.size - WINDOW) / HOP + 1
        val hann = DoubleArray(WINDOW) { 0.5 - 0.5 * cos(2 * PI * it / (WINDOW - 1)) }
        val re = DoubleArray(WINDOW)
        val im = DoubleArray(WINDOW)
        val bins = WINDOW / 2
        var prev = DoubleArray(bins)
        val flux = DoubleArray(frames)
        var magTotal = 0.0
        for (f in 0 until frames) {
            val start = f * HOP
            for (i in 0 until WINDOW) {
                re[i] = x[start + i] * hann[i]
                im[i] = 0.0
            }
            fft(re, im)
            val mag = DoubleArray(bins) { k -> ln(1.0 + 100.0 * sqrt(re[k] * re[k] + im[k] * im[k])) }
            var sum = 0.0
            for (k in 1 until bins) magTotal += mag[k]
            for (k in 1 until bins) {
                val d = mag[k] - prev[k]
                if (d > 0) sum += d
            }
            flux[f] = sum
            prev = mag
        }
        // 最初のフレームは無音からの立ち上がりになるので除外して判定
        val fluxTotal = flux.sum() - flux[0]
        if (magTotal <= 0.0 || fluxTotal / magTotal < MIN_FLUX_RATIO) return null
        // 平均を引いて半波整流（定常成分を除く）
        val mean = flux.average()
        for (i in flux.indices) flux[i] = max(0.0, flux[i] - mean)
        return flux
    }

    private fun autocorrelationTempo(onset: DoubleArray, fps: Double): TempoEstimate? {
        val minLag = max(1, (60.0 * fps / maxBpm).toInt())
        val maxLag = (60.0 * fps / minBpm).toInt() + 1
        if (onset.size <= maxLag * 2) return null

        val ac = DoubleArray(maxLag + 2)
        for (lag in 0..maxLag + 1) {
            var s = 0.0
            for (i in 0 until onset.size - lag) s += onset[i] * onset[i + lag]
            ac[lag] = s / (onset.size - lag)
        }
        if (ac[0] <= 0.0) return null

        var bestLag = -1
        var bestScore = 0.0
        var scoreSum = 0.0
        var count = 0
        for (lag in minLag..maxLag) {
            val bpm = 60.0 * fps / lag
            val octave = log2(bpm / priorCenterBpm) / priorOctaves
            val score = ac[lag] * exp(-0.5 * octave * octave)
            scoreSum += score
            count++
            if (score > bestScore) {
                bestScore = score
                bestLag = lag
            }
        }
        if (bestLag <= 0 || count == 0) return null

        // 放物線補間でラグをサブフレーム精度にする
        val y0 = ac[bestLag - 1]
        val y1 = ac[bestLag]
        val y2 = ac[bestLag + 1]
        val denom = y0 - 2 * y1 + y2
        val shift = if (abs(denom) > 1e-12) (0.5 * (y0 - y2) / denom).coerceIn(-0.5, 0.5) else 0.0
        val bpm = 60.0 * fps / (bestLag + shift)

        val confidence = (bestScore / (scoreSum / count)).toFloat()
        if (confidence < minConfidence) return null
        return TempoEstimate((bpm * 10).roundToInt() / 10f, confidence)
    }

    /** in-place 基数2 FFT */
    private fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2 * PI / len
            val wr = cos(ang)
            val wi = sin(ang)
            var i = 0
            while (i < n) {
                var cr = 1.0
                var ci = 0.0
                for (k in 0 until len / 2) {
                    val a = i + k
                    val b = a + len / 2
                    val tr = re[b] * cr - im[b] * ci
                    val ti = re[b] * ci + im[b] * cr
                    re[b] = re[a] - tr
                    im[b] = im[a] - ti
                    re[a] += tr
                    im[a] += ti
                    val ncr = cr * wr - ci * wi
                    ci = cr * wi + ci * wr
                    cr = ncr
                }
                i += len
            }
            len = len shl 1
        }
    }

    private companion object {
        const val TARGET_RATE = 11025
        const val WINDOW = 1024
        const val HOP = 128
        /** スペクトル全体に対する立ち上がり量の最小比 */
        const val MIN_FLUX_RATIO = 0.01
    }
}
