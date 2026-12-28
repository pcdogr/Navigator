package au.phev.copilot.ui.planner

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import au.phev.copilot.core.geo.GeoPoint
import au.phev.copilot.core.i18n.AppLanguage
import au.phev.copilot.domain.model.EnergyMode
import au.phev.copilot.domain.model.ScoredEnergyStop
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapView

/**
 * 路线与补能站双模可视化预览：
 * - 默认：零延迟、100% 离线可用的矢量走廊雷达图（标注路线轨迹、Top 推荐油/电站点与被剪枝点位）；
 * - 可一键切换至 MapLibre 原生交互式地图视图 (`org.maplibre.gl:android-sdk`)。
 */
@Composable
fun RouteCorridorPreviewCard(
    routePoints: List<GeoPoint>,
    stops: List<ScoredEnergyStop>,
    showInteractiveMapLibre: Boolean,
    onToggleMapMode: () -> Unit,
    language: AppLanguage
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (language.isZh) "路线走廊与补能点分布" else "Corridor & Stop Map",
                style = MaterialTheme.typography.titleSmall
            )
            OutlinedButton(
                onClick = onToggleMapMode,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = if (showInteractiveMapLibre) {
                        if (language.isZh) "切换离线雷达图" else "Schematic View"
                    } else {
                        if (language.isZh) "切换 MapLibre 地图" else "MapLibre Map"
                    },
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }

        if (showInteractiveMapLibre) {
            SafeMapLibreBox(routePoints = routePoints, language = language)
        } else {
            OfflineCorridorCanvas(routePoints = routePoints, stops = stops)
        }

        // 图例
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            LegendDot(Color(0xFF2E7D32), if (language.isZh) "推荐油站" else "Top Fuel")
            LegendDot(Color(0xFF1565C0), if (language.isZh) "推荐充电" else "Top EV")
            LegendDot(Color(0xFF9E9E9E), if (language.isZh) "已剪枝" else "Pruned")
        }
    }
}

@Composable
private fun LegendDot(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(color)
        )
        Text(text = text, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun OfflineCorridorCanvas(
    routePoints: List<GeoPoint>,
    stops: List<ScoredEnergyStop>
) {
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(155.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF16202A))
            .padding(14.dp)
    ) {
        val allLats = routePoints.map { it.lat } + stops.map { it.candidate.lat }
        val allLngs = routePoints.map { it.lng } + stops.map { it.candidate.lng }
        if (allLats.isEmpty() || allLngs.isEmpty()) return@Canvas

        val minLat = allLats.min()
        val maxLat = (allLats.max()).let { if (it - minLat < 0.01) minLat + 0.01 else it }
        val minLng = allLngs.min()
        val maxLng = (allLngs.max()).let { if (it - minLng < 0.01) minLng + 0.01 else it }

        fun toOffset(lat: Double, lng: Double): Offset {
            val xRatio = ((lng - minLng) / (maxLng - minLng)).toFloat().coerceIn(0f, 1f)
            val yRatio = (1.0 - (lat - minLat) / (maxLat - minLat)).toFloat().coerceIn(0f, 1f)
            return Offset(
                x = 12f + xRatio * (size.width - 24f),
                y = 12f + yRatio * (size.height - 24f)
            )
        }

        if (routePoints.size >= 2) {
            val path = Path()
            val first = toOffset(routePoints.first().lat, routePoints.first().lng)
            path.moveTo(first.x, first.y)
            for (pt in routePoints.drop(1)) {
                val o = toOffset(pt.lat, pt.lng)
                path.lineTo(o.x, o.y)
            }
            drawPath(
                path = path,
                color = Color(0xFF4DD0E1),
                style = Stroke(width = 6f, cap = StrokeCap.Round)
            )
        }

        stops.forEach { stop ->
            val pos = toOffset(stop.candidate.lat, stop.candidate.lng)
            val pinColor = when {
                !stop.recommended -> Color(0xFF78909C)
                stop.candidate.mode == EnergyMode.FUEL -> Color(0xFF66BB6A)
                else -> Color(0xFF42A5F5)
            }
            drawCircle(
                color = Color.White,
                radius = if (stop.recommended) 10f else 6f,
                center = pos
            )
            drawCircle(
                color = pinColor,
                radius = if (stop.recommended) 7.5f else 4.5f,
                center = pos
            )
        }
    }
}

@Composable
private fun SafeMapLibreBox(
    routePoints: List<GeoPoint>,
    language: AppLanguage
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var initFailed by remember { mutableStateOf(false) }

    val mapView = remember {
        runCatching {
            MapLibre.getInstance(context)
            MapView(context).apply {
                onCreate(null)
                getMapAsync { map ->
                    map.setStyle("https://demotiles.maplibre.org/style.json")
                    val mid = routePoints.getOrNull(routePoints.size / 2) ?: GeoPoint(-33.4, 151.3)
                    map.cameraPosition = CameraPosition.Builder()
                        .target(LatLng(mid.lat, mid.lng))
                        .zoom(7.8)
                        .build()
                }
            }
        }.onFailure {
            initFailed = true
        }.getOrNull()
    }

    if (initFailed || mapView == null) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(155.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xFF263238)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = if (language.isZh) "当前设备环境不支持 OpenGL MapView，请使用离线雷达图"
                else "MapLibre OpenGL unavailable on this device; use Schematic View.",
                color = Color.White,
                style = MaterialTheme.typography.bodySmall
            )
        }
        return
    }

    DisposableEffect(lifecycleOwner, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                Lifecycle.Event.ON_DESTROY -> mapView.onDestroy()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    AndroidView(
        factory = { mapView },
        modifier = Modifier
            .fillMaxWidth()
            .height(175.dp)
            .clip(RoundedCornerShape(12.dp))
    )
}
