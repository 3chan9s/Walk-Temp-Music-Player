package com.beatwalk.app.di

import android.content.Context
import androidx.room.Room
import com.beatwalk.app.BuildConfig
import com.beatwalk.app.data.local.BeatWalkDatabase
import com.beatwalk.app.data.local.CalibrationDao
import com.beatwalk.app.data.local.MusicDao
import com.beatwalk.app.data.remote.AuthInterceptor
import com.beatwalk.app.data.remote.DeezerApi
import com.beatwalk.app.data.remote.RateLimitInterceptor
import com.beatwalk.app.data.remote.SpotifyWebApi
import com.beatwalk.app.data.remote.TokenAuthenticator
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.util.concurrent.TimeUnit
import javax.inject.Qualifier
import javax.inject.Singleton

/** 認証ヘッダーを付けない OkHttpClient（トークンエンドポイント用） */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class PlainHttpClient

/** アプリ全体のライフサイクルに紐づく CoroutineScope */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ApplicationScope

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun provideJson(): Json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        coerceInputValues = true
    }

    @Provides
    @Singleton
    @ApplicationScope
    fun provideApplicationScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Provides
    @Singleton
    @PlainHttpClient
    fun providePlainClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    @Provides
    @Singleton
    fun provideApiClient(
        @PlainHttpClient base: OkHttpClient,
        authInterceptor: AuthInterceptor,
        rateLimitInterceptor: RateLimitInterceptor,
        authenticator: TokenAuthenticator,
    ): OkHttpClient = base.newBuilder()
        // 曲名・アーティスト名を日本の Spotify アプリと同じ表記で受け取る（指定しないと「Kenshi Yonezu」のような英語表記になる）
        .addInterceptor { chain -> chain.proceed(chain.request().newBuilder().header("Accept-Language", "ja").build()) }
        .addInterceptor(rateLimitInterceptor)
        .addInterceptor(authInterceptor)
        .authenticator(authenticator)
        .apply {
            if (BuildConfig.DEBUG) {
                addInterceptor(HttpLoggingInterceptor().setLevel(HttpLoggingInterceptor.Level.BASIC))
            }
        }
        .build()

    @Provides
    @Singleton
    fun provideSpotifyWebApi(client: OkHttpClient, json: Json): SpotifyWebApi = Retrofit.Builder()
        .baseUrl("https://api.spotify.com/")
        .client(client)
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
        .build()
        .create(SpotifyWebApi::class.java)

    /** Deezer は認証不要なので Spotify のトークンを付けないクライアントを使う */
    @Provides
    @Singleton
    fun provideDeezerApi(@PlainHttpClient client: OkHttpClient, json: Json): DeezerApi = Retrofit.Builder()
        .baseUrl("https://api.deezer.com/")
        .client(client)
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
        .build()
        .create(DeezerApi::class.java)

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): BeatWalkDatabase =
        Room.databaseBuilder(context, BeatWalkDatabase::class.java, "beatwalk.db")
            .addMigrations(BeatWalkDatabase.MIGRATION_1_2, BeatWalkDatabase.MIGRATION_2_3, BeatWalkDatabase.MIGRATION_3_4)
            .build()

    @Provides
    fun provideMusicDao(db: BeatWalkDatabase): MusicDao = db.musicDao()

    @Provides
    fun provideCalibrationDao(db: BeatWalkDatabase): CalibrationDao = db.calibrationDao()

    @Provides
    fun provideWalkHistoryDao(db: BeatWalkDatabase): com.beatwalk.app.data.local.WalkHistoryDao = db.walkHistoryDao()
}
