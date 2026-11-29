package uk.beertool.web

import kotlinx.html.*
import kotlinx.serialization.builtins.ListSerializer
import uk.beertool.batch.Batch
import uk.beertool.batch.BatchSummary
import uk.beertool.batch.attenuation
import uk.beertool.brewhouse.BrewhouseJson
import uk.beertool.brewhouse.Reading
import uk.beertool.brewing.MAX_GRAVITY
import uk.beertool.common.Page
import uk.beertool.common.asPercent
import uk.beertool.common.fmt
import uk.beertool.common.formatAmount
import uk.beertool.recipe.Recipe
import uk.beertool.recipe.RecipeStats
import uk.beertool.recipe.waterReport
import uk.beertool.user.User
import java.time.LocalDate

internal fun FlowContent.batchTable(brews: List<BatchSummary>, showRecipe: Boolean, canWrite: Boolean) {
    scrollTable("fit") {
        thead {
            tr {
                th(classes = if (showRecipe) null else "col-grow") { +"Brewed" }
                if (showRecipe) th(classes = "col-grow") { +"Recipe" }
                th { +"Status" }
                th(classes = "num") { +"OG" }
                th(classes = "num hide-sm") { +"FG" }
                th(classes = "num") { +"ABV" }
            }
        }
        tbody {
            brews.forEach { brew ->
                val b = brew.batch
                tr {
                    td(if (showRecipe) "tnum" else "tnum col-grow") {
                        a(href = "/recipes/${brew.recipeNo}/batches/${b.no}", classes = "row-name") { +fmt(b.brewDate) }
                        if (!showRecipe) span("muted") { +" #${b.no}" }
                    }
                    if (showRecipe) td("col-grow") {
                        +brew.recipeName
                        span("muted") { +" #${b.no}" }
                    }
                    td {
                        when {
                            b.isOnBrewDay && canWrite -> a(href = "/recipes/${brew.recipeNo}/batches/${b.no}/brew") { +"Brew day" }
                            b.isOnBrewDay -> +"Brew day"
                            b.isFermenting -> +"Fermenting"
                            else -> +"Packaged ${fmt(b.packagedDate)}"
                        }
                    }
                    numCell(b.measuredOg, 3)
                    td("num hide-sm") { +fmt(b.measuredFg, 3) }
                    numCell(b.abv, 1)
                }
            }
        }
    }
}

fun HTML.batchLogPage(user: User, brews: Page<BatchSummary>) {
    page("Brew log", user) {
        h1 { +"Brew log" }
        if (brews.total == 0) {
            div("empty") { +"Nothing brewed yet. Open a recipe and log a brew." }
            actionBar { btnLink("/recipes", "Go to recipes", Icon.BACK) }
        } else {
            batchTable(brews.items, showRecipe = true, canWrite = user.canWrite)
            pager(brews) { p -> "/batches?page=$p" }
        }
    }
}

fun HTML.batchViewPage(user: User, batch: Batch, recipe: Recipe, estimate: RecipeStats, readings: List<Reading> = emptyList()) {
    val base = "/recipes/${recipe.no}/batches/${batch.no}"
    page("Brew #${batch.no} of ${recipe.name}", user) {
        h1 {
            +recipe.name
            span("title-num") { +" #${batch.no}" }
        }

        if (batch.brewDate != null) p("lede") {
            span("nowrap") { +"Brewed ${fmt(batch.brewDate)}" }
            if (batch.packagedDate != null) span("nowrap") { +" · packaged ${fmt(batch.packagedDate)}" }
        }
        actionBar {
            if (user.canWrite) {
                if (batch.isOnBrewDay) {
                    btnLink("$base/brew", "Brew day", Icon.BREW, style = ButtonStyle.PRIMARY)
                } else {
                    btnLink("$base/edit", "Edit brew", Icon.EDIT, style = ButtonStyle.PRIMARY)
                }
                if (batch.isFermenting) btnPost("$base/packaged", "Packaged today", Icon.PACKAGE)
            }
            btnLink("/recipes/${recipe.no}", "Recipe", Icon.BACK)
            if (user.canWrite) deleteButton("$base/delete", "Delete this brew?")
        }

        sectionHead("Measured")
        div("stats") { measuredTiles(batch) }

        sectionHead("Volumes")
        volumesTable(recipe, batch)

        if (readings.size >= 2) {
            sectionHead("Temperature")
            val dataId = "readings-data"
            div("bh-chart") { attributes["data-readings"] = dataId }
            script(type = "application/json") { id = dataId; unsafe { +BrewhouseJson.encodeToString(ListSerializer(Reading.serializer()), readings) } }
            js("temp-chart.js")
        }

        sectionHead("Recipe estimate")
        div("stats") { statsTiles(estimate) }
        p("muted") { +"Assumed efficiency ${fmt(recipe.efficiency.asPercent(), 0)}%." }

        batch.water?.let { waterSummary(it.water, recipe.waterReport(it, user.preferences)) }

        batch.notes?.takeIf { it.isNotBlank() }?.let {
            sectionHead("Notes")
            p("notes") { +it }
        }
    }
}

private fun FlowContent.volumesTable(recipe: Recipe, batch: Batch) {
    scrollTable("fit") {
        thead { tr { th { +"Volume" }; th(classes = "num") { +"Planned (L)" }; th(classes = "num") { +"Actual (L)" } } }
        tbody {
            fun row(name: String, planned: Double?, actual: Double?) = tr {
                td { +name }; numCell(planned, 1); numCell(actual, 1)
            }
            row("Pre-boil", recipe.preBoilVolumeL, batch.measuredPreBoilVolumeL)
            row("Post-boil", recipe.postBoilVolumeL, batch.measuredPostBoilVolumeL)
            row("Fermenter", recipe.fermenterVolumeL, batch.measuredFermenterVolumeL)
        }
    }
}

private fun DIV.measuredTiles(batch: Batch) {
    statTile("OG", fmt(batch.measuredOg, 3), null)
    statTile("FG", fmt(batch.measuredFg, 3), null)
    statTile("ABV", fmt(batch.abv, 1), "%", accent = true)
    statTile("Attenuation", fmt(batch.attenuation?.asPercent(), 0), "%")

    statTile("Efficiency", fmt(batch.mashEfficiency?.asPercent(), 0), "%", last = true)
}

fun HTML.batchFormPage(user: User, recipe: Recipe, batch: Batch?, estimate: RecipeStats, packageToday: Boolean = false) {
    val editing = batch != null
    page(if (editing) "Edit brew" else "Log a brew", user) {
        h1 { +(if (editing) "Edit brew" else "Log a brew") }
        p("lede") { +"Recipe: "; a(href = "/recipes/${recipe.no}") { +recipe.name } }

        if (packageToday) div("notice") { +"Enter the final gravity to finish packaging." }

        val action = if (batch != null) "/recipes/${recipe.no}/batches/${batch.no}" else "/recipes/${recipe.no}/batches"
        form(action = action, method = FormMethod.post) {
            fieldGrid(columns = 2) {
                field("Brew date") {
                    dateInput(name = "brewDate") {
                        value = batch?.brewDate?.toString() ?: LocalDate.now().toString()
                    }
                }
                field("Packaged") {
                    dateInput(name = "packagedDate") {
                        value = batch?.packagedDate?.toString() ?: (if (packageToday) LocalDate.now().toString() else "")
                    }
                }
            }
            val readings = ReadingInputs(recipe, batch, estimate)
            fieldGrid(columns = 2) {
                readingField(readings.og)
                readingField(readings.fg) { if (packageToday) attributes["autofocus"] = "autofocus" }
            }
            fieldGrid(columns = 3) {
                readingField(readings.preBoil)
                readingField(readings.postBoil)
                readingField(readings.fermenter)
            }
            fieldGrid(columns = 1) {
                field("Notes") { textArea { name = "notes"; +(batch?.notes ?: "") } }
            }

            actionBar {
                submitInput { value = if (editing) "Save changes" else "Log brew" }
                btnLink(
                    if (batch != null) "/recipes/${recipe.no}/batches/${batch.no}" else "/recipes/${recipe.no}",
                    "Cancel", Icon.BACK,
                )
            }
        }
    }
}

internal class ReadingInput(val name: String, val label: String, val value: Double?, val plan: String?, val step: String, val max: String)

// The plan shows as placeholder text marked as such, so a blank field reads as "not measured" rather than a value already saved.
internal class ReadingInputs(recipe: Recipe, batch: Batch?, estimate: RecipeStats) {
    val og = ReadingInput("measuredOg", "OG", batch?.measuredOg, plan(estimate.og, 3), "0.001", GRAVITY_MAX)
    val fg = ReadingInput("measuredFg", "FG", batch?.measuredFg, plan(estimate.fg, 3), "0.001", GRAVITY_MAX)
    val preBoil = ReadingInput("measuredPreBoilVolumeL", "Pre-boil (L)", batch?.measuredPreBoilVolumeL, plan(recipe.preBoilVolumeL, 1), VOLUME_STEP, VOLUME_MAX)
    val postBoil = ReadingInput("measuredPostBoilVolumeL", "Post-boil (L)", batch?.measuredPostBoilVolumeL, plan(recipe.postBoilVolumeL, 1), VOLUME_STEP, VOLUME_MAX)
    val fermenter = ReadingInput("measuredFermenterVolumeL", "Fermenter (L)", batch?.measuredFermenterVolumeL, plan(recipe.fermenterVolumeL, 1), VOLUME_STEP, VOLUME_MAX)
}

private fun plan(value: Double?, places: Int) = value?.let { fmt(it, places) }

// A small test pot or a jug's markings call for tenths of a litre.
private const val VOLUME_STEP = "0.1"

// Gravity may be typed as points, so the cap is the points form of the highest gravity.
private val GRAVITY_MAX = formatAmount(MAX_GRAVITY * 1000)
private val VOLUME_MAX = formatAmount(VOLUME_L.endInclusive)

internal fun FlowContent.readingField(input: ReadingInput, attrs: INPUT.() -> Unit = {}) = field(input.label) {
    numberInput(name = input.name) {
        value = input.value?.toString().orEmpty()
        input.plan?.let {
            placeholder = "plan $it"
            attributes["data-plan"] = it
        }
        numAttrs(input.step, input.max)
        attrs()
    }
}
