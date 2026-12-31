package au.phev.copilot.core.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import androidx.core.content.ContextCompat
import au.phev.copilot.core.geo.GeoPoint
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * 为首页“📍 当前 GPS 位置”提供毫秒级缓存定位或 4 秒超时单次实时定位。
 */
@Singleton
class CurrentLocationProvider @Inject constructor(
    @ApplicationContext private val context: Context
) {
    fun hasForegroundLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    @SuppressLint("MissingPermission")
    suspend fun getCurrentGeoPoint(): GeoPoint? {
        if (!hasForegroundLocationPermission()) return null
        val client = LocationServices.getFusedLocationProviderClient(context)

        val lastLoc: Location? = withTimeoutOrNull(1_500L) {
            suspendCancellableCoroutine { cont ->
                client.lastLocation
                    .addOnSuccessListener { loc -> if (cont.isActive) cont.resume(loc) }
                    .addOnFailureListener { if (cont.isActive) cont.resume(null) }
            }
        }

        val nowMs = System.currentTimeMillis()
        if (lastLoc != null && nowMs - lastLoc.time <= 5 * 60 * 1000L) {
            return GeoPoint(lastLoc.latitude, lastLoc.longitude)
        }

        val freshLoc: Location? = withTimeoutOrNull(4_000L) {
            val cts = CancellationTokenSource()
            suspendCancellableCoroutine { cont ->
                cont.invokeOnCancellation { cts.cancel() }
                client.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, cts.token)
                    .addOnSuccessListener { loc -> if (cont.isActive) cont.resume(loc) }
                    .addOnFailureListener { if (cont.isActive) cont.resume(null) }
            }
        }

        val chosen = freshLoc ?: lastLoc ?: return null
        return GeoPoint(chosen.latitude, chosen.longitude)
    }
}
