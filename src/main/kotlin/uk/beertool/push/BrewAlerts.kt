package uk.beertool.push

import uk.beertool.brewhouse.Phase
import uk.beertool.brewhouse.Session
import uk.beertool.common.fmt
import uk.beertool.recipe.BoilAddition
import kotlin.math.roundToInt

// The key tells one alert from another within a run, so the same one is never sent twice.
data class BrewAlert(val key: String, val title: String, val body: String)

// What the brewer must do now, read from the change between two brewhouse reports. With no earlier report, as after a
// beertool restart, nothing is announced: whatever came due meanwhile is already past.
fun brewAlerts(previous: Session?, current: Session, additions: List<BoilAddition>): List<BrewAlert> {
    if (previous == null || previous.batchId != current.batchId) return emptyList()
    val entered = current.phase != previous.phase
    val whirlpool = additions.filter { it.whirlpool }
    return when {
        entered && current.phase == Phase.DOUGH_IN ->
            listOf(BrewAlert("dough_in", "Strike water is ready", ""))
        entered && current.phase == Phase.MASHED ->
            listOf(BrewAlert("mashed", "Mash done", ""))
        entered && current.phase == Phase.FAULT ->
            // Each fault is its own alert, so a second one in the same run still reaches the brewer.
            listOf(BrewAlert("fault-${current.updatedAt.epochSecond}", "Heating stopped", "${current.fault ?: "The brewhouse reported a fault"}."))
        entered && current.phase == Phase.COOLING -> withChill(dueAdditions(previous, current, additions), fmt(current.targetC, 0))
        entered && current.phase == Phase.WHIRLPOOL -> dueAdditions(previous, current, additions) + listOf(
            BrewAlert("whirlpool", "Whirlpool: chiller off, add now", whirlpool.joinToString(", ") { it.what } + standNote(current.whirlpoolLeftMin)),
        )
        entered && current.phase == Phase.DONE && (previous.whirlpoolLeftMin ?: Double.MAX_VALUE) <= RAN_OUT_MIN ->
            listOf(BrewAlert("stand_done", "Whirlpool stand done", ""))
        else -> dueAdditions(previous, current, additions)
    }
}

// Flame-out is also when chilling starts, so its additions and the chill go out as one alert rather than two in a row.
private fun withChill(due: List<BrewAlert>, tempC: String): List<BrewAlert> {
    val flameOut = boilKey(FLAME_OUT)
    if (due.none { it.key == flameOut }) return due + BrewAlert("cooling", "Boil done: start chilling", "The whirlpool additions go in at $tempC °C.")
    return due.map { if (it.key == flameOut) it.copy(body = "${it.body}. Then chill to $tempC °C for the whirlpool.") else it }
}

private const val FLAME_OUT = 0

private fun boilKey(minute: Int) = "boil-$minute"

// A clock last seen this close to zero ran out rather than being stopped early; the Brew Day page uses the same minute.
private const val RAN_OUT_MIN = 1.0

// A stand at 100 °C starts straight after the boil, without cooling first.
private val AFTER_BOIL = setOf(Phase.DONE, Phase.COOLING, Phase.WHIRLPOOL)

private fun standNote(leftMin: Double?) = leftMin?.roundToInt()?.takeIf { it > 0 }?.let { ". Stand $it min." } ?: "."

// An addition is due as the boil's time left passes its minute. A boil that ran out reaches flame-out; one stopped early
// does not. Whirlpool additions wait for the whirlpool, not flame-out.
private fun dueAdditions(previous: Session, current: Session, additions: List<BoilAddition>): List<BrewAlert> {
    val before = previous.boilLeftMin ?: if (previous.phase == Phase.BOIL_HEAT) Double.MAX_VALUE else return emptyList()
    val ranOut = previous.phase == Phase.BOIL && current.phase in AFTER_BOIL && before <= RAN_OUT_MIN
    val now = when {
        current.phase == Phase.BOIL -> current.boilLeftMin ?: return emptyList()
        ranOut -> 0.0
        else -> return emptyList()
    }
    return additions.filter { !it.whirlpool && it.minutesBeforeEnd < before && it.minutesBeforeEnd >= now }
        .groupBy { it.minutesBeforeEnd }
        .map { (minute, due) ->
            BrewAlert(boilKey(minute), if (minute == FLAME_OUT) "Flame-out: add now" else "Add at $minute min", due.joinToString(", ") { it.what })
        }
}
