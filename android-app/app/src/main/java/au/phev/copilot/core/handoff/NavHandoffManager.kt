package au.phev.copilot.core.handoff

import android.content.Context
import android.content.Intent
import android.net.Uri
import au.phev.copilot.core.geo.GeoPoint
import au.phev.copilot.engine.service.CoPilotForegroundService

/**
 * 一键 Deep-Link 唤起 Google Maps（含途经补能点 + 终点）或 Waze，并同步拉起后台 P0 强预警守护服务。
 */
object NavHandoffManager {

    fun handoffToGoogleMapsWithGuard(
        context: Context,
        stop: GeoPoint,
        destination: GeoPoint
    ): Boolean {
        CoPilotForegroundService.startGpsGuard(context)
        return launchGoogleMapsWithStop(context, stop, destination)
    }

    fun handoffToWazeWithGuard(
        context: Context,
        stop: GeoPoint
    ): Boolean {
        CoPilotForegroundService.startGpsGuard(context)
        return launchWazeToStop(context, stop)
    }

    fun launchGoogleMapsWithStop(
        context: Context,
        stop: GeoPoint,
        destination: GeoPoint
    ): Boolean {
        val uri = Uri.parse(
            "https://www.google.com/maps/dir/?api=1" +
                "&destination=${destination.lat},${destination.lng}" +
                "&waypoints=${stop.lat},${stop.lng}" +
                "&travelmode=driving"
        )
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            setPackage("com.google.android.apps.maps")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrElse {
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            false
        }
    }

    fun launchWazeToStop(
        context: Context,
        stop: GeoPoint
    ): Boolean {
        val uri = Uri.parse("https://waze.com/ul?ll=${stop.lat},${stop.lng}&navigate=yes")
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            setPackage("com.waze")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrElse {
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            false
        }
    }
}
