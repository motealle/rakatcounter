package ir.rakatcounter.app

import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.*

internal data class PrayerCity(val name: String, val latitude: Double, val longitude: Double)
internal val prayerCities = listOf(
    PrayerCity("تهران", 35.6892, 51.3890),
    PrayerCity("مشهد", 36.2972, 59.6067),
    PrayerCity("قم", 34.6416, 50.8746),
    PrayerCity("اصفهان", 32.6546, 51.6680),
    PrayerCity("شیراز", 29.5918, 52.5837),
    PrayerCity("تبریز", 38.0800, 46.2919),
    PrayerCity("اهواز", 31.3183, 48.6706)
)
internal val iranZone: ZoneId = ZoneId.of("Asia/Tehran")

internal fun displayedRakat(completed: Int, goal: Int, inSecondSajda: Boolean): Int =
    (completed + if (inSecondSajda) 0 else 1).coerceIn(1, goal.coerceAtLeast(1))

internal fun defaultPrayer(minute: Int, times: PrayerTimes?, finished: Set<String>): String {
    val schedule = times ?: PrayerTimes(300, 420, 720, 1080)
    return schedule.advise(minute, finished) ?: when {
        minute < schedule.dawn -> "عشا"
        minute < schedule.noon -> if ("صبح" in finished) "ظهر" else "صبح"
        minute < schedule.sunset -> when {
            "ظهر" in finished && "عصر" in finished -> "مغرب"
            "ظهر" in finished || minute >= schedule.noon + 150 -> "عصر"
            else -> "ظهر"
        }
        minute >= schedule.sunset + 75 -> "عشا"
        else -> "مغرب"
    }
}

internal data class PrayerTimes(val dawn: Int, val sunrise: Int, val noon: Int, val sunset: Int) {
    fun advise(minute: Int, finished: Set<String>): String? = when {
        minute in dawn until sunrise && "صبح" !in finished -> "صبح"
        minute in noon until sunset && "ظهر" in finished && "عصر" !in finished -> "عصر"
        minute in noon until minOf(sunset, noon + 150) && "ظهر" !in finished -> "ظهر"
        minute in sunset until (sunset + 75) && "مغرب" !in finished -> "مغرب"
        minute >= sunset && "عشا" !in finished -> "عشا"
        else -> null
    }

    companion object {
        fun calculate(now: ZonedDateTime, city: PrayerCity, correction: Int): PrayerTimes {
            val gamma = 2 * PI / 365 * (now.dayOfYear - 1)
            val eq = 229.18 * (0.000075 + 0.001868 * cos(gamma) - 0.032077 * sin(gamma)
                - 0.014615 * cos(2 * gamma) - 0.040849 * sin(2 * gamma))
            val dec = 0.006918 - .399912 * cos(gamma) + .070257 * sin(gamma) -
                .006758 * cos(2 * gamma) + .000907 * sin(2 * gamma) -
                .002697 * cos(3 * gamma) + .00148 * sin(3 * gamma)
            val lat = Math.toRadians(city.latitude)
            val transit = 720 - 4 * city.longitude - eq + now.offset.totalSeconds / 60.0 + correction
            fun hourAngle(zenith: Double): Double =
                Math.toDegrees(acos(((cos(Math.toRadians(zenith)) - sin(lat) * sin(dec)) /
                    (cos(lat) * cos(dec))).coerceIn(-1.0, 1.0))) * 4.0
            return PrayerTimes(
                (transit - hourAngle(107.7)).roundToInt(),
                (transit - hourAngle(90.833)).roundToInt(),
                transit.roundToInt(),
                (transit + hourAngle(94.5)).roundToInt()
            )
        }

        fun display(minutes: Int): String =
            LocalTime.ofSecondOfDay(minutes.coerceIn(0, 1439) * 60L).toString()
    }
}
