package au.phev.copilot.ui.profile

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import au.phev.copilot.data.local.dao.VehicleDao
import au.phev.copilot.data.local.entity.VehicleProfileEntity
import au.phev.copilot.data.repository.SyncRepository
import au.phev.copilot.domain.model.Powertrain
import au.phev.copilot.domain.model.SupportedFuelGrade
import au.phev.copilot.ui.theme.LocalAppLanguage
import au.phev.copilot.ui.theme.LocalStrings
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

@HiltViewModel
class ProfileViewModel @Inject constructor(
    private val vehicleDao: VehicleDao,
    private val syncRepo: SyncRepository
) : ViewModel() {

    val vehicles: StateFlow<List<VehicleProfileEntity>> = vehicleDao.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        viewModelScope.launch { syncRepo.ensureLocalSeedData() }
    }

    fun setActive(id: String) {
        viewModelScope.launch { vehicleDao.setActiveProfile(id) }
    }

    fun saveProfile(entity: VehicleProfileEntity) {
        viewModelScope.launch {
            vehicleDao.upsert(entity)
            if (entity.isActive) {
                vehicleDao.setActiveProfile(entity.id)
            }
        }
    }

    fun deleteProfile(id: String) {
        viewModelScope.launch {
            if (vehicles.value.size > 1) {
                vehicleDao.deleteById(id)
                val remaining = vehicles.value.filterNot { it.id == id }
                if (remaining.none { it.isActive } && remaining.isNotEmpty()) {
                    vehicleDao.setActiveProfile(remaining.first().id)
                }
            }
        }
    }

    fun addTemplate(kind: String) {
        val id = "veh_${UUID.randomUUID().toString().take(8)}"
        val entity = when (kind) {
            "UTE" -> VehicleProfileEntity(
                id = id,
                name = "BYD Shark 6 PHEV Ute",
                powertrain = Powertrain.PHEV.name,
                fuelGrade = "U91",
                tankCapacityL = 60.0,
                hevLPer100km = 7.9,
                evKwhPer100km = 22.0,
                batteryUsableKwh = 23.0,
                maxAcKw = 7.0,
                maxDcKw = 55.0,
                connectorsCsv = "Type2,CCS2"
            )
            "ICE" -> VehicleProfileEntity(
                id = id,
                name = "Petrol / Hybrid Family SUV",
                powertrain = Powertrain.ICE.name,
                fuelGrade = "U91",
                tankCapacityL = 55.0,
                hevLPer100km = 6.5,
                evKwhPer100km = 18.0,
                batteryUsableKwh = 0.0,
                maxAcKw = 0.0,
                maxDcKw = 0.0,
                connectorsCsv = ""
            )
            else -> VehicleProfileEntity(
                id = id,
                name = "PHEV Mid-Size SUV",
                powertrain = Powertrain.PHEV.name,
                fuelGrade = "U91",
                tankCapacityL = 60.0,
                hevLPer100km = 6.0,
                evKwhPer100km = 17.5,
                batteryUsableKwh = 15.0,
                maxAcKw = 7.0,
                maxDcKw = 18.0,
                connectorsCsv = "Type2,CCS2"
            )
        }
        viewModelScope.launch {
            vehicleDao.upsert(entity)
            vehicleDao.setActiveProfile(id)
        }
    }
}

@Composable
fun ProfileScreen(
    viewModel: ProfileViewModel = hiltViewModel()
) {
    val profiles by viewModel.vehicles.collectAsStateWithLifecycle()
    val S = LocalStrings.current
    val lang = LocalAppLanguage.current
    var editingProfile by remember { mutableStateOf<VehicleProfileEntity?>(null) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 核心铁律：亏电油耗醒目警示横幅
        item {
            Surface(
                color = Color(0xFFFFF8E1),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = S.depletedFuelWarningBanner,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF5D4037),
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        // 一键新增模板胶囊
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(S.addFromTemplateTitle, style = MaterialTheme.typography.titleSmall)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(onClick = { viewModel.addTemplate("SUV") }) {
                        Text(S.tplPhevSuv, style = MaterialTheme.typography.labelMedium)
                    }
                    FilledTonalButton(onClick = { viewModel.addTemplate("UTE") }) {
                        Text(S.tplPhevUte, style = MaterialTheme.typography.labelMedium)
                    }
                    FilledTonalButton(onClick = { viewModel.addTemplate("ICE") }) {
                        Text(S.tplIceCar, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }

        items(profiles, key = { it.id }) { prof ->
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = prof.name,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "${prof.powertrain} · ${prof.fuelGrade} · Tank ${prof.tankCapacityL.toInt()}L",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (prof.isActive) {
                            Surface(
                                color = Color(0xFFE8F5E9),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        Icons.Default.CheckCircle,
                                        contentDescription = null,
                                        tint = Color(0xFF2E7D32),
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = S.activeTag,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color(0xFF1B5E20),
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        } else {
                            OutlinedButton(onClick = { viewModel.setActive(prof.id) }) {
                                Text(S.setActiveBtn, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }

                    val specsText = if (prof.powertrain == Powertrain.ICE.name) {
                        if (lang.isZh) "油耗: ${prof.hevLPer100km} L/100km"
                        else "Fuel: ${prof.hevLPer100km} L/100km"
                    } else {
                        if (lang.isZh)
                            "真实亏电油耗: ${prof.hevLPer100km} L/100km · 纯电电耗: ${prof.evKwhPer100km} kWh/100km\n" +
                                "可用电池: ${prof.batteryUsableKwh} kWh · AC ${prof.maxAcKw}kW / DC ${prof.maxDcKw}kW (${prof.connectorsCsv})"
                        else
                            "Depleted HEV: ${prof.hevLPer100km} L/100km · EV: ${prof.evKwhPer100km} kWh/100km\n" +
                                "Usable Batt: ${prof.batteryUsableKwh} kWh · AC ${prof.maxAcKw}kW / DC ${prof.maxDcKw}kW (${prof.connectorsCsv})"
                    }
                    Text(text = specsText, style = MaterialTheme.typography.bodySmall)

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { editingProfile = prof }) {
                            Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(S.editBtn)
                        }
                        if (profiles.size > 1) {
                            IconButton(onClick = { viewModel.deleteProfile(prof.id) }) {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    editingProfile?.let { target ->
        EditVehicleDialog(
            initial = target,
            onDismiss = { editingProfile = null },
            onSave = { updated ->
                viewModel.saveProfile(updated)
                editingProfile = null
            }
        )
    }
}

@Composable
private fun EditVehicleDialog(
    initial: VehicleProfileEntity,
    onDismiss: () -> Unit,
    onSave: (VehicleProfileEntity) -> Unit
) {
    val S = LocalStrings.current
    val lang = LocalAppLanguage.current
    var name by remember { mutableStateOf(initial.name) }
    var fuelGrade by remember { mutableStateOf(initial.fuelGrade) }
    var hevText by remember { mutableStateOf(initial.hevLPer100km.toString()) }
    var evText by remember { mutableStateOf(initial.evKwhPer100km.toString()) }
    var tankText by remember { mutableStateOf(initial.tankCapacityL.toString()) }
    var maxAcText by remember { mutableStateOf(initial.maxAcKw.toString()) }
    var maxDcText by remember { mutableStateOf(initial.maxDcKw.toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (lang.isZh) "编辑车型能耗参数" else "Edit Vehicle Profile") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(if (lang.isZh) "车型名称" else "Vehicle Name") },
                    singleLine = true
                )
                Text(
                    text = if (lang.isZh) "默认燃油标号" else "Default Fuel Grade",
                    style = MaterialTheme.typography.labelMedium
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SupportedFuelGrade.entries.forEach { g ->
                        FilterChip(
                            selected = SupportedFuelGrade.fromCode(fuelGrade) == g,
                            onClick = { fuelGrade = g.code },
                            label = { Text(g.displayLabel(lang)) }
                        )
                    }
                }
                OutlinedTextField(
                    value = tankText,
                    onValueChange = { tankText = it },
                    label = { Text(if (lang.isZh) "油箱容量 (L)" else "Tank Capacity (L)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = hevText,
                    onValueChange = { hevText = it },
                    label = {
                        Text(
                            if (lang.isZh) "真实亏电油耗 (L/100km) *必填亏电值"
                            else "Depleted HEV Fuel (L/100km) *Charge-Sustaining"
                        )
                    },
                    singleLine = true
                )
                if (initial.powertrain != Powertrain.ICE.name) {
                    OutlinedTextField(
                        value = evText,
                        onValueChange = { evText = it },
                        label = { Text(if (lang.isZh) "纯电电耗 (kWh/100km)" else "EV Consumption (kWh/100km)") },
                        singleLine = true
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = maxAcText,
                            onValueChange = { maxAcText = it },
                            label = { Text("Max AC (kW)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = maxDcText,
                            onValueChange = { maxDcText = it },
                            label = { Text("Max DC (kW)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                onSave(
                    initial.copy(
                        name = name.ifBlank { initial.name },
                        fuelGrade = fuelGrade.ifBlank { "U91" },
                        tankCapacityL = tankText.toDoubleOrNull()?.coerceIn(20.0, 150.0) ?: initial.tankCapacityL,
                        hevLPer100km = hevText.toDoubleOrNull()?.coerceIn(2.5, 25.0) ?: initial.hevLPer100km,
                        evKwhPer100km = evText.toDoubleOrNull()?.coerceIn(8.0, 45.0) ?: initial.evKwhPer100km,
                        maxAcKw = maxAcText.toDoubleOrNull()?.coerceAtLeast(0.0) ?: initial.maxAcKw,
                        maxDcKw = maxDcText.toDoubleOrNull()?.coerceAtLeast(0.0) ?: initial.maxDcKw
                    )
                )
            }) {
                Text(S.saveBtn)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(S.cancelBtn) }
        }
    )
}
