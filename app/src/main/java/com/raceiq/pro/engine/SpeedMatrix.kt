package com.raceiq.pro.engine

enum class TrackType(val label: String, val bnLabel: String) {
    EXPRESSWAY("Expressway", "এক্সপ্রেসওয়ে"),
    HIGHWAY("Highway", "হাইওয়ে"),
    DIRT("Dirt", "মাটি/ডার্ট"),
    BUMPY("Bumpy", "উঁচু-নিচু"),
    DESERT("Desert", "মরুভূমি"),
    POTHOLES("Potholes", "খানাখন্দ"),
    UNKNOWN("???", "অজানা");

    companion object {
        val knownTypes: List<TrackType> = entries.filter { it != UNKNOWN }
    }
}

enum class Vehicle(val label: String, val baseOdds: Double) {
    SUPERCAR("Supercar", 4.7),
    SPORTS_CAR("Sports Car", 3.6),
    CAR("Car", 2.7),
    SUV("SUV", 2.6),
    ORV("ORV", 2.1),
    STOCK_CAR("Stock Car", 2.5),
    MONSTER_TRUCK("Monster Truck", 2.6),
    MOTORCYCLE("Motorcycle", 3.7),
    ATV("ATV", 3.5)
}

/**
 * Chamet Race-এর ৬টি ট্র্যাক ও ৯টি গাড়ির যাচাইকৃত ৬x৯ স্পিড ম্যাট্রিক্স (km/h)
 */
object SpeedMatrix {
    val speeds: Map<TrackType, Map<Vehicle, Double>> = mapOf(
        TrackType.EXPRESSWAY to mapOf(
            Vehicle.SUPERCAR to 390.0, Vehicle.SPORTS_CAR to 300.0, Vehicle.CAR to 235.0,
            Vehicle.SUV to 180.0, Vehicle.ORV to 140.0, Vehicle.MONSTER_TRUCK to 110.0,
            Vehicle.STOCK_CAR to 100.0, Vehicle.MOTORCYCLE to 94.0, Vehicle.ATV to 80.0
        ),
        TrackType.HIGHWAY to mapOf(
            Vehicle.SUPERCAR to 320.0, Vehicle.SPORTS_CAR to 240.0, Vehicle.CAR to 180.0,
            Vehicle.SUV to 143.0, Vehicle.ORV to 112.0, Vehicle.STOCK_CAR to 100.0,
            Vehicle.MONSTER_TRUCK to 99.0, Vehicle.MOTORCYCLE to 89.0, Vehicle.ATV to 80.0
        ),
        TrackType.DIRT to mapOf(
            Vehicle.SUV to 134.0, Vehicle.CAR to 130.0, Vehicle.SPORTS_CAR to 120.0,
            Vehicle.SUPERCAR to 100.0, Vehicle.ORV to 92.0, Vehicle.MOTORCYCLE to 81.0,
            Vehicle.STOCK_CAR to 80.0, Vehicle.ATV to 76.0, Vehicle.MONSTER_TRUCK to 66.0
        ),
        TrackType.BUMPY to mapOf(
            Vehicle.MONSTER_TRUCK to 99.0, Vehicle.ORV to 91.0, Vehicle.MOTORCYCLE to 81.0,
            Vehicle.STOCK_CAR to 80.0, Vehicle.SUV to 76.0, Vehicle.CAR to 75.0,
            Vehicle.ATV to 72.0, Vehicle.SPORTS_CAR to 66.0, Vehicle.SUPERCAR to 60.0
        ),
        TrackType.DESERT to mapOf(
            Vehicle.STOCK_CAR to 80.0, Vehicle.ATV to 72.0, Vehicle.ORV to 70.0,
            Vehicle.MOTORCYCLE to 63.0, Vehicle.SUV to 57.0, Vehicle.MONSTER_TRUCK to 55.0,
            Vehicle.CAR to 50.0, Vehicle.SPORTS_CAR to 45.0, Vehicle.SUPERCAR to 40.0
        ),
        TrackType.POTHOLES to mapOf(
            Vehicle.MONSTER_TRUCK to 77.0, Vehicle.ATV to 72.0, Vehicle.MOTORCYCLE to 68.0,
            Vehicle.STOCK_CAR to 60.0, Vehicle.ORV to 49.0, Vehicle.SUV to 48.0,
            Vehicle.CAR to 45.0, Vehicle.SPORTS_CAR to 36.0, Vehicle.SUPERCAR to 32.0
        )
    )

    fun getSpeed(track: TrackType, vehicle: Vehicle): Double =
        speeds[track]?.get(vehicle) ?: 80.0
}
