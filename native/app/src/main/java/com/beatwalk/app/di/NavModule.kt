package com.beatwalk.app.di

import com.beatwalk.app.BuildConfig
import com.beatwalk.app.data.nav.FareRepository
import com.beatwalk.app.data.nav.PlaceSearchRepository
import com.beatwalk.app.data.nav.odpt.OdptApi
import com.beatwalk.app.data.nav.odpt.OdptFareRepository
import com.beatwalk.app.data.nav.RouteRepository
import com.beatwalk.app.data.nav.StationExitRepository
import com.beatwalk.app.data.nav.TransitRouteRepository
import com.beatwalk.app.data.nav.osm.NominatimApi
import com.beatwalk.app.data.nav.osm.NominatimPlaceSearch
import com.beatwalk.app.data.nav.osm.NominatimStationExits
import com.beatwalk.app.data.nav.osm.WikidataApi
import com.beatwalk.app.data.nav.osm.OsrmApi
import com.beatwalk.app.data.nav.osm.OsrmRouteRepository
import com.beatwalk.app.data.nav.osm.TransitousApi
import com.beatwalk.app.data.nav.osm.TransitousRouteRepository
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import javax.inject.Qualifier
import javax.inject.Singleton

/** OpenStreetMap 系サービス用（利用規約に沿った User-Agent 付き）の OkHttpClient */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class OsmHttpClient

/**
 * ナビゲーションの地図・検索・経路の提供元。
 * Google Maps に替えるときは、Google 版の PlaceSearchRepository / RouteRepository を作り、
 * 下の @Binds の 2 行を差し替える（地図表示は ui/nav/map/NavMap.kt の 1 か所）。
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class NavModule {

    @Binds
    abstract fun bindPlaceSearch(impl: NominatimPlaceSearch): PlaceSearchRepository

    @Binds
    abstract fun bindRoute(impl: OsrmRouteRepository): RouteRepository

    @Binds
    abstract fun bindTransit(impl: TransitousRouteRepository): TransitRouteRepository

    @Binds
    abstract fun bindStationExits(impl: NominatimStationExits): StationExitRepository

    @Binds
    @Singleton
    abstract fun bindFares(impl: OdptFareRepository): FareRepository

    companion object {
        /** アプリ名とバージョンだけを含む（個人情報は入れない） */
        val USER_AGENT = "BeatWalk/${BuildConfig.VERSION_NAME} (Android; ${BuildConfig.APPLICATION_ID})"

        @Provides
        @Singleton
        @OsmHttpClient
        fun provideOsmClient(@PlainHttpClient base: OkHttpClient): OkHttpClient = base.newBuilder()
            .addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().header("User-Agent", USER_AGENT).build())
            }
            .build()

        @Provides
        @Singleton
        fun provideNominatimApi(@OsmHttpClient client: OkHttpClient, json: Json): NominatimApi = Retrofit.Builder()
            .baseUrl("https://nominatim.openstreetmap.org/")
            .client(client)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(NominatimApi::class.java)

        @Provides
        @Singleton
        fun provideOsrmApi(@OsmHttpClient client: OkHttpClient, json: Json): OsrmApi = Retrofit.Builder()
            .baseUrl("https://routing.openstreetmap.de/")
            .client(client)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(OsrmApi::class.java)

        @Provides
        @Singleton
        fun provideTransitousApi(@OsmHttpClient client: OkHttpClient, json: Json): TransitousApi = Retrofit.Builder()
            .baseUrl("https://api.transitous.org/")
            .client(client)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(TransitousApi::class.java)

        /** 場所の検索の補い（Wikidata） */
        @Provides
        @Singleton
        fun provideWikidataApi(@OsmHttpClient client: OkHttpClient, json: Json): WikidataApi = Retrofit.Builder()
            .baseUrl("https://www.wikidata.org/")
            .client(client)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(WikidataApi::class.java)

        /** 運賃（公共交通オープンデータセンター）。キーは URL の acl:consumerKey で渡す */
        @Provides
        @Singleton
        fun provideOdptApi(@OsmHttpClient client: OkHttpClient, json: Json): OdptApi = Retrofit.Builder()
            .baseUrl("https://api.odpt.org/")
            .client(client)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(OdptApi::class.java)
    }
}
