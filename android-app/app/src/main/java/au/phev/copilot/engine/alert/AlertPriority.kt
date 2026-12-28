package au.phev.copilot.engine.alert

enum class AlertPriority(val weight: Int) {
    P0_FINE(100),      // 测速 / 闯红灯 / 手机安全带 / 区间测速 / 生效中 School Zone / 超速
    P1_HAZARD(70),     // 事故 / 封路 / 洪水 / 山火 / 施工
    P2_TRAFFIC(40),    // 拥堵变更
    P3_ENERGY(10)      // 顺路低价油站/充电站提示
}

enum class AlertPointType {
    FIXED_SPEED,
    RED_LIGHT_SPEED,
    MOBILE_ZONE,
    PHONE_SEATBELT,
    P2P_START,
    P2P_END,
    SCHOOL_ZONE,
    HAZARD
}

enum class AlertCueType {
    P0_URGENT_TRIPLE,  // 超速死磕高穿透三连音
    P0_NORMAL_DOUBLE,  // 常规罚款点位双响音
    P1_HAZARD_LOW,     // 道路危险低沉双响
    P3_SAVE_DING       // 省钱轻柔叮咚
}

data class AlertEvent(
    val id: String,
    val priority: AlertPriority,
    val cueType: AlertCueType,
    val spokenText: String,
    val speedLimitKmh: Int? = null,
    val distanceMeters: Int? = null,
    val isOverspeed: Boolean = false
)
