package uk.beertool.web

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalDate

class BatchFormTest {

    @Test
    fun `should map the measured volumes, carry the recipe id, and trim the notes`() {
        val form = BatchForm(
            measuredPreBoilVolumeL = 26.0,
            measuredPostBoilVolumeL = 21.0,
            measuredFermenterVolumeL = 18.0,
            notes = "  cloudy runnings  ",
        )

        val draft = form.toNewBatch(recipeId = 7)

        draft.recipeId shouldBe 7
        draft.measuredPreBoilVolumeL shouldBe 26.0
        draft.measuredPostBoilVolumeL shouldBe 21.0
        draft.measuredFermenterVolumeL shouldBe 18.0
        draft.notes shouldBe "cloudy runnings"
    }

    @Test
    fun `should read a blank notes box as no note`() {
        BatchForm(notes = "   ").toNewBatch(recipeId = 1).notes.shouldBeNull()
    }

    @Test
    fun `should read gravity typed as points the same as gravity typed in full`() {
        val form = BatchForm(measuredOg = 1052.0, measuredFg = 1.010)

        val draft = form.toNewBatch(recipeId = 1)

        draft.measuredOg shouldBe 1.052
        draft.measuredFg shouldBe 1.010
    }

    @Test
    fun `should refuse a gravity that is neither a gravity nor gravity points`() {
        val form = BatchForm(measuredOg = 52.0)

        val error = shouldThrow<InvalidInput> { form.toNewBatch(recipeId = 1) }

        error.message shouldBe "That OG doesn't look like a gravity. Enter it as 1.052 or 1052."
    }

    @Test
    fun `should refuse a measured volume of zero`() {
        val form = BatchForm(measuredPostBoilVolumeL = 0.0)

        shouldThrow<InvalidInput> { form.toNewBatch(recipeId = 1) }
    }

    @Test
    fun `should refuse an FG at or above the OG, as swapped readings would log a negative ABV`() {
        val form = BatchForm(measuredOg = 1.010, measuredFg = 1.042)

        val error = shouldThrow<InvalidInput> { form.toNewBatch(recipeId = 1) }

        error.message shouldBe "The FG must be lower than the OG."
    }

    @Test
    fun `should refuse a packaged date before the brew date`() {
        val form = BatchForm(brewDate = LocalDate.of(2026, 10, 10), packagedDate = LocalDate.of(2026, 10, 1))

        val error = shouldThrow<InvalidInput> { form.toNewBatch(recipeId = 1) }

        error.message shouldBe "The packaged date is before the brew date."
    }

    @Test
    fun `should refuse a packaged date in the future but allow tomorrow for a clock ahead of the server`() {
        val today = LocalDate.of(2026, 11, 29)

        val tomorrow = BatchForm(packagedDate = today.plusDays(1)).toNewBatch(recipeId = 1, today = today)
        val error = shouldThrow<InvalidInput> { BatchForm(packagedDate = today.plusDays(14)).toNewBatch(recipeId = 1, today = today) }

        tomorrow.packagedDate shouldBe today.plusDays(1)
        error.message shouldBe "The packaged date is in the future."
    }
}
