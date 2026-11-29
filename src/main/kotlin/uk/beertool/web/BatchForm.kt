package uk.beertool.web

import kotlinx.serialization.Serializable
import uk.beertool.batch.NewBatch
import java.time.LocalDate

@Serializable
data class BatchForm(
    @Serializable(with = BlankAsNullDate::class) val brewDate: LocalDate? = null,
    @Serializable(with = BlankAsNullDate::class) val packagedDate: LocalDate? = null,
    @Serializable(with = BlankAsNullDouble::class) val measuredOg: Double? = null,
    @Serializable(with = BlankAsNullDouble::class) val measuredFg: Double? = null,
    @Serializable(with = BlankAsNullDouble::class) val measuredPreBoilVolumeL: Double? = null,
    @Serializable(with = BlankAsNullDouble::class) val measuredPostBoilVolumeL: Double? = null,
    @Serializable(with = BlankAsNullDouble::class) val measuredFermenterVolumeL: Double? = null,
    val notes: String = "",
)

fun BatchForm.toNewBatch(recipeId: Long, today: LocalDate = LocalDate.now()): NewBatch {
    val og = measuredOg.gravity("OG")
    val fg = measuredFg.gravity("FG")
    if (og != null && fg != null && fg >= og) throw InvalidInput("The FG must be lower than the OG.")
    if (packagedDate != null && brewDate != null && packagedDate < brewDate) throw InvalidInput("The packaged date is before the brew date.")
    // A day's grace, as the brewer's clock may already be on tomorrow while the server's is not.
    if (packagedDate != null && packagedDate > today.plusDays(1)) throw InvalidInput("The packaged date is in the future.")
    return newBatch(recipeId, og, fg)
}

private fun BatchForm.newBatch(recipeId: Long, og: Double?, fg: Double?) = NewBatch(
    recipeId = recipeId,
    brewDate = brewDate,
    packagedDate = packagedDate,
    measuredOg = og,
    measuredFg = fg,
    measuredPreBoilVolumeL = measuredPreBoilVolumeL.within("Pre-boil volume", VOLUME_L),
    measuredPostBoilVolumeL = measuredPostBoilVolumeL.within("Post-boil volume", VOLUME_L),
    measuredFermenterVolumeL = measuredFermenterVolumeL.within("Fermenter volume", VOLUME_L),
    notes = notes.trim().ifBlank { null },
)

@Serializable
data class BrewWaterForm(val water: WaterForm = WaterForm())
