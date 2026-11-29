package uk.beertool.web

import io.ktor.http.encodeURLQueryComponent
import kotlinx.html.*
import uk.beertool.batch.Batch
import uk.beertool.batch.BatchSummary
import uk.beertool.batch.BrewInfo
import uk.beertool.common.MISSING
import uk.beertool.common.Page
import uk.beertool.common.asPercent
import uk.beertool.common.fmt
import uk.beertool.common.prettify
import uk.beertool.recipe.Recipe
import uk.beertool.recipe.RecipeStats
import uk.beertool.recipe.RecipeSummary
import uk.beertool.recipe.inBrewOrder
import uk.beertool.recipe.mashGrainKg
import uk.beertool.recipe.mashWater
import uk.beertool.recipe.unmaltedFraction
import uk.beertool.recipe.waterReport
import uk.beertool.user.BrewerPreferences
import uk.beertool.user.User

fun HTML.recipeListPage(user: User, recipes: Page<RecipeSummary>, brews: Map<Long, BrewInfo>, term: String) {
    page("Recipes", user) {
        if (user.canWrite) pageHead("Recipes") { btnLink("/recipes/new", "New recipe", Icon.PLUS, style = ButtonStyle.PRIMARY) }
        else h1 { +"Recipes" }

        form(action = "/recipes", method = FormMethod.get, classes = "search") {
            searchInput(name = "q") {
                value = term
                placeholder = "Search recipes, malts, hops, yeast…"
                attributes["aria-label"] = "Search recipes"
            }
            submitInput(classes = "btn") { value = "Search" }
            if (term.isNotBlank()) btnLink("/recipes", "Clear", Icon.BACK)
        }

        if (recipes.total == 0) {
            div("empty") {
                if (term.isBlank()) +"No recipes yet."
                else +"Nothing matches “$term”."
            }
            return@page
        }
        scrollTable("fit") {
            thead {
                tr {
                    th(classes = "col-grow") { +"Recipe" }
                    th(classes = "num") { +"ABV" }
                    th(classes = "num") { +"IBU" }
                    th(classes = "num") { +"EBC" }
                    th(classes = "hide-sm") { +"Brewed" }
                }
            }
            tbody {
                recipes.items.forEach { r ->
                    val brewed = brews[r.id]
                    tr {
                        td("col-grow") {
                            a(href = "/recipes/${r.no}", classes = "row-name") { +r.name }
                            span("row-sub") { +(r.style ?: "No style") }
                        }
                        td("num") { +fmt(r.stats.abv, 1) }
                        td("num") { +fmt(r.stats.ibu, 0) }
                        td("num") { +fmt(r.stats.colourEbc, 0) }
                        td("tnum hide-sm") { brewedCell(brewed) }
                    }
                }
            }
        }
        pager(recipes) { p -> recipesHref(term, p) }
    }
}

private fun recipesHref(term: String, page: Int) =
    if (term.isBlank()) "/recipes?page=$page" else "/recipes?q=${term.encodeURLQueryComponent()}&page=$page"

private fun TD.brewedCell(brewed: BrewInfo?) {
    if (brewed == null || brewed.count == 0) {
        span("muted") { +MISSING }
        return
    }
    +"${brewed.count}×"
    brewed.lastBrewed?.let { span("muted") { +" · last $it" } }
}

private fun <T> FlowContent.billTable(
    heading: String,
    rows: List<T>,
    header: TR.() -> Unit,
    tableClass: String = "bill",
    row: TR.(T) -> Unit,
) {
    if (rows.isEmpty()) return
    sectionHead(heading)
    scrollTable(tableClass) {
        thead { tr { header() } }
        tbody { rows.forEach { item -> tr { row(item) } } }
    }
}

private fun FlowContent.fermentableStages(recipe: Recipe) {
    val bill = recipe.fermentables.inBrewOrder()
    if (bill.isEmpty()) return
    val totalKg = bill.sumOf { it.amountKg }
    sectionHead("Fermentables")
    FERMENTABLE_SECTIONS.forEach { section ->
        val rows = bill.filter { it.usage == section.usage }
        if (rows.isEmpty()) return@forEach
        div("stage") {
            stageTitle(section.label)
            val extract = rows.any { it.extractPercent != null }
            scrollTable("bill ferm") {
                thead { tr { fermentableStageColumns(section, extract, share = totalKg > 0) } }
                tbody {
                    rows.forEach { f ->
                        tr {
                            td { +f.name }
                            numCell(f.amountKg, decimals = 3)
                            td { +prettify(f.type.name) }
                            if (totalKg > 0) numCell(f.amountKg / totalKg * 100, decimals = 0) else emptyCell()
                            if (section.usage.takesTime) numCell(f.boilTimeMin) else emptyCell()
                            numCell(f.colourEbc, decimals = 0)
                            if (extract) numCell(f.extractPercent, decimals = 1) else emptyCell()
                        }
                    }
                }
            }
        }
    }
}

private fun FlowContent.hopStages(recipe: Recipe, prefs: BrewerPreferences) {
    val hops = recipe.hops.inBrewOrder()
    if (hops.isEmpty()) return
    sectionHead("Hops")
    HOP_SECTIONS.forEach { section ->
        val rows = hops.filter { it.usage == section.usage }
        if (rows.isEmpty()) return@forEach
        div("stage") {
            stageTitle(prettify(section.usage.name), section.note(prefs, recipe.boilTimeMin))
            scrollTable("bill hops") {
                thead { tr { hopStageColumns(section) } }
                tbody {
                    rows.forEach { h ->
                        tr {
                            td { +h.name }
                            numCell(h.amountG, decimals = 0)
                            emptyCell()
                            emptyCell()
                            if (section.timeField != null) numCell(section.timeOf(h)) else emptyCell()
                            emptyCell()
                            numCell(h.alphaAcid, decimals = 1)
                        }
                    }
                }
            }
        }
    }
}

fun HTML.recipeViewPage(user: User, recipe: Recipe, stats: RecipeStats, brews: List<BatchSummary>, activeBrewDay: Batch?) {
    page(recipe.name, user) {
        h1 { +recipe.name }

        p("lede") {
            +(recipe.style ?: "No style")
            BeerStyles.urlFor(recipe.style)?.let { url ->
                +" "
                a(href = url, classes = "bjcp-link") { target = "_blank"; attributes["rel"] = "noopener"; +"↗ BJCP" }
            }
        }

        if (user.canWrite) actionBar {
            if (activeBrewDay != null) btnLink("/recipes/${recipe.no}/batches/${activeBrewDay.no}/brew", "Resume brew day", Icon.BREW, style = ButtonStyle.PRIMARY)
            else btnPost("/recipes/${recipe.no}/brew-day", "Start brew day", Icon.BREW, style = ButtonStyle.PRIMARY)
            btnLink("/recipes/${recipe.no}/edit", "Edit recipe", Icon.EDIT)
            deleteButton("/recipes/${recipe.no}/delete", "Delete “${recipe.name}” and all its brews?")
        }
        recipe.description?.let { p { +it } }

        sectionHead("Batch")
        div("stats") { brewDayTiles(recipe) }

        sectionHead("Estimates")
        div("stats") { statsTiles(stats) }

        mashWaterTiles(recipe, user.preferences)

        billTable("Mash", recipe.mashSteps, TR::mashHead, "bill mash") { m ->
            stepNumberCell()
            numCell(m.tempC, decimals = 1)
            emptyCell()
            emptyCell()
            numCell(m.timeMin)
            emptyCell()
            emptyCell()
        }

        fermentableStages(recipe)
        unmaltedWarning(recipe.unmaltedFraction())

        hopStages(recipe, user.preferences)

        billTable("Yeasts", recipe.yeasts.inBrewOrder(), TR::yeastHead, "bill yeasts") { y ->
            td { +y.name }
            emptyCell()
            emptyCell()
            td { +prettify(y.usage.name) }
            emptyCell()
            emptyCell()
            numCell(y.attenuation.asPercent(), decimals = 0)
        }

        billTable("Extras", recipe.extras.inBrewOrder(), TR::extraHead, "bill extras") { e ->
            td { +e.name }
            numCell(e.amount, decimals = 1)
            td { +e.unit.code }
            td { +prettify(e.usage.name) }
            numCell(e.boilTimeMin)
            emptyCell()
            emptyCell()
        }

        waterSummary(recipe.water, recipe.waterReport(user.preferences))

        sectionHead("Brews") {
            if (user.canWrite) btnLink("/recipes/${recipe.no}/batches/new", "Log a brew", Icon.BREW)
        }
        if (brews.isEmpty()) div("empty") { +"Not brewed yet." }
        else batchTable(brews, showRecipe = false, canWrite = user.canWrite)
    }
}

// What to measure out before brew day, from the brewer's mash thickness and grain absorption.
private fun FlowContent.mashWaterTiles(recipe: Recipe, prefs: BrewerPreferences) {
    val water = recipe.mashWater(prefs.mashThicknessLPerKg, prefs.grainAbsorptionLPerKg) ?: return
    sectionHead("Mash water")
    div("stats") {
        statTile("Grain", fmt(recipe.mashGrainKg(), 2), "kg")
        statTile("Strike", fmt(water.strikeVolumeL, 1), "L")
        statTile("Strike temp", fmt(water.strikeTempC, 1), "°C", accent = true)
        statTile("Sparge", fmt(water.spargeVolumeL, 1), "L")
    }
}
