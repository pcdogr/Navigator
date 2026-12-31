package au.phev.copilot.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room.Room
import au.phev.copilot.BuildConfig
import au.phev.copilot.data.local.AppDatabase
import au.phev.copilot.data.local.dao.AlertPointDao
import au.phev.copilot.data.local.dao.EvTariffDao
import au.phev.copilot.data.local.dao.VehicleDao
import au.phev.copilot.data.remote.CoPilotApi
import au.phev.copilot.domain.algorithm.PhevEnergyScorer
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

/**
 * 允许在设置页动态修改后端 Worker URL 而无需重启进程。
 */
@Singleton
class DynamicBaseUrlHolder {
    @Volatile
    var baseUrl: String = BuildConfig.API_BASE_URL
}

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, "au_phev_copilot.db")
            .addMigrations(AppDatabase.MIGRATION_1_2)
            .fallbackToDestructiveMigration()
            .build()

    @Provides
    fun provideVehicleDao(db: AppDatabase): VehicleDao = db.vehicleDao()

    @Provides
    fun provideAlertPointDao(db: AppDatabase): AlertPointDao = db.alertPointDao()

    @Provides
    fun provideEvTariffDao(db: AppDatabase): EvTariffDao = db.evTariffDao()

    @Provides
    @Singleton
    fun provideDataStore(@ApplicationContext context: Context): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(
            produceFile = { context.preferencesDataStoreFile("copilot_user_settings") }
        )

    @Provides
    @Singleton
    fun provideJson(): Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
    }

    @Provides
    @Singleton
    fun provideDynamicBaseUrlHolder(): DynamicBaseUrlHolder = DynamicBaseUrlHolder()

    @Provides
    @Singleton
    fun provideOkHttpClient(urlHolder: DynamicBaseUrlHolder): OkHttpClient {
        val logger = HttpLoggingInterceptor().apply {
            level = HttpLoggingInterceptor.Level.BASIC
        }
        return OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val req = chain.request()
                val targetBase = urlHolder.baseUrl.toHttpUrlOrNull()
                val rewritten = if (targetBase != null) {
                    val newUrl = req.url.newBuilder()
                        .scheme(targetBase.scheme)
                        .host(targetBase.host)
                        .port(targetBase.port)
                        .build()
                    req.newBuilder().url(newUrl).build()
                } else {
                    req
                }
                chain.proceed(rewritten)
            }
            .addInterceptor(logger)
            .build()
    }

    @Provides
    @Singleton
    fun provideCoPilotApi(okHttp: OkHttpClient, json: Json): CoPilotApi {
        val contentType = "application/json".toMediaType()
        return Retrofit.Builder()
            .baseUrl(BuildConfig.API_BASE_URL)
            .client(okHttp)
            .addConverterFactory(json.asConverterFactory(contentType))
            .build()
            .create(CoPilotApi::class.java)
    }

    @Provides
    @Singleton
    fun providePhevEnergyScorer(): PhevEnergyScorer = PhevEnergyScorer()
}
