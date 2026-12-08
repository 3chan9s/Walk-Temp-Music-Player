package com.beatwalk.app.domain

/**
 * 歩いている間のテンポから「その人の早歩きのテンポ」を見つける。
 *
 * 2 秒ごとのテンポを受け取り、直近 1 分間ずっと安定して歩けていたら、その 1 分の平均を返す。
 * 呼び出し側は、これまでの最大値より大きければ早歩きのテンポとして覚える。
 * 走っているとき（平均が [MAX_WALK_BPM] 超）や、テンポが大きくぶれているときは返さない。
 */
class BriskTempoLearner {
    private val samples = ArrayDeque<Pair<Long, Double>>()

    /** @param bpm 今の歩行テンポ。歩いていなければ null（1 分の計測をやり直す） */
    fun onSample(nowMs: Long, bpm: Double?): Double? {
        if (bpm == null) {
            samples.clear()
            return null
        }
        samples.addLast(nowMs to bpm)
        while (samples.isNotEmpty() && nowMs - samples.first().first > WINDOW_MS) samples.removeFirst()
        if (nowMs - samples.first().first < WINDOW_MS - SLACK_MS || samples.size < MIN_SAMPLES) return null
        val values = samples.map { it.second }
        val avg = values.average()
        if (values.max() - values.min() > MAX_SPREAD_BPM) return null
        if (avg !in MIN_WALK_BPM..MAX_WALK_BPM) return null
        return avg
    }

    fun reset() = samples.clear()

    companion object {
        const val WINDOW_MS = 60_000L
        private const val SLACK_MS = 3_000L
        /** 2 秒ごとなら 1 分で約 30 個。取りこぼしを見込んで少なめ */
        private const val MIN_SAMPLES = 20
        /** 1 分間のテンポの幅がこれより大きいと、安定して歩けていないとみなす */
        private const val MAX_SPREAD_BPM = 20.0
        private const val MIN_WALK_BPM = 90.0
        /** これより速いと走っているとみなす */
        const val MAX_WALK_BPM = 165.0
    }
}
