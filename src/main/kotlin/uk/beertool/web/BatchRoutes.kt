package uk.beertool.web

import io.ktor.resources.Resource
import io.ktor.server.html.respondHtml
import io.ktor.server.resources.get
import io.ktor.server.resources.post
import io.ktor.server.response.respondRedirect
import io.ktor.server.routing.Route
import uk.beertool.batch.BatchRepository
import uk.beertool.brewhouse.BrewhouseReadingRepository
import uk.beertool.common.paginate
import uk.beertool.recipe.snapshot
import uk.beertool.recipe.stats
import java.time.LocalDate

@Resource("/batches")
class BatchesRes(val page: Int = 1)

@Resource("/recipes/{recipeNo}/batches")
class RecipeBatchesRes(val recipeNo: Int)

@Resource("/recipes/{recipeNo}/batches/new")
class BatchNewRes(val recipeNo: Int)

@Resource("/recipes/{recipeNo}/batches/{no}")
class BatchRes(val recipeNo: Int, val no: Int)

@Resource("/recipes/{recipeNo}/batches/{no}/edit")
class BatchEditRes(val recipeNo: Int, val no: Int, val packageToday: Boolean = false)

@Resource("/recipes/{recipeNo}/batches/{no}/brew")
class BatchBrewRes(val recipeNo: Int, val no: Int, val saved: Boolean = false, val finish: Boolean = false)

@Resource("/recipes/{recipeNo}/batches/{no}/water")
class BatchWaterRes(val recipeNo: Int, val no: Int)

@Resource("/recipes/{recipeNo}/batches/{no}/packaged")
class BatchPackagedRes(val recipeNo: Int, val no: Int)

@Resource("/recipes/{recipeNo}/batches/{no}/delete")
class BatchDeleteRes(val recipeNo: Int, val no: Int)

@Resource("/recipes/{recipeNo}/brew-day")
class RecipeStartBrewRes(val recipeNo: Int)

@Resource("/brew")
class CurrentBrewRes

fun Route.batchRoutes() {
    get<BatchesRes> { res ->
        withUser { call, user ->
            call.respondHtml { batchLogPage(user, BatchRepository.listByUser(user.id).paginate(res.page)) }
        }
    }

    get<BatchNewRes> { res ->
        withRecipe(res.recipeNo, write = true) { call, user, recipe ->
            call.respondHtml { batchFormPage(user, recipe, null, recipe.stats(user.preferences.whirlpool)) }
        }
    }

    post<RecipeBatchesRes> { res ->
        withRecipe(res.recipeNo, write = true) { call, user, recipe ->
            val created = BatchRepository.create(user.id, call.receiveForm<BatchForm>().toNewBatch(recipe.id))
            if (created == null) call.respondRedirect("/recipes")
            else call.respondRedirect("/recipes/${recipe.no}/batches/${created.no}")
        }
    }

    get<BatchRes> { res ->
        withBatch(res.recipeNo, res.no) { call, user, recipe, batch ->
            val readings = BrewhouseReadingRepository.forBatch(batch.id)
            call.respondHtml { batchViewPage(user, batch, recipe, recipe.stats(user.preferences.whirlpool), readings) }
        }
    }

    get<BatchEditRes> { res ->
        withBatch(res.recipeNo, res.no, write = true) { call, user, recipe, batch ->
            call.respondHtml { batchFormPage(user, recipe, batch, recipe.stats(user.preferences.whirlpool), res.packageToday) }
        }
    }

    post<BatchRes> { res ->
        withBatch(res.recipeNo, res.no, write = true) { call, user, recipe, batch ->
            BatchRepository.update(batch.id, user.id, call.receiveForm<BatchForm>().toNewBatch(recipe.id))
            call.respondRedirect("/recipes/${recipe.no}/batches/${batch.no}")
        }
    }

    post<RecipeStartBrewRes> { res ->
        withRecipe(res.recipeNo, write = true) { call, user, recipe ->
            val target = BatchRepository.startBrewDay(recipe.id, user.id, LocalDate.now())
            if (target == null) call.respondRedirect("/recipes")
            else call.respondRedirect("/recipes/${recipe.no}/batches/${target.no}/brew")
        }
    }

    // The home-screen app opens here, so on brew day it lands on the brew rather than the recipe list.
    get<CurrentBrewRes> {
        withUser { call, user ->
            val current = BatchRepository.listByUser(user.id).firstOrNull { it.batch.isOnBrewDay }?.takeIf { user.canWrite }
            if (current == null) call.respondRedirect("/recipes")
            else call.respondRedirect("/recipes/${current.recipeNo}/batches/${current.batch.no}/brew")
        }
    }

    get<BatchBrewRes> { res ->
        withBatch(res.recipeNo, res.no, write = true) { call, user, recipe, batch ->
            if (!batch.isOnBrewDay) return@withBatch call.respondRedirect("/recipes/${recipe.no}/batches/${batch.no}")
            call.respondHtml { brewDayPage(user, batch, recipe, recipe.stats(user.preferences.whirlpool), saved = res.saved) }
        }
    }

    post<BatchBrewRes> { res ->
        withBatch(res.recipeNo, res.no, write = true) { call, user, recipe, batch ->
            // A page left open on another phone after Finish would otherwise blank the OG and reopen brew day.
            if (!batch.isOnBrewDay) return@withBatch call.respondRedirect("/recipes/${recipe.no}/batches/${batch.no}")
            val updated = BatchRepository.update(batch.id, user.id, call.receiveForm<BatchForm>().toNewBatch(recipe.id))
            // Without an OG the brew is still on brew day, so a Finish that lacks one goes back to the Chill stage.
            if (res.finish && updated?.isOnBrewDay == false) call.respondRedirect("/recipes/${recipe.no}/batches/${batch.no}")
            else call.respondRedirect("/recipes/${recipe.no}/batches/${batch.no}/brew?saved=true" + if (res.finish) "#chill" else "")
        }
    }

    post<BatchWaterRes> { res ->
        withBatch(res.recipeNo, res.no, write = true) { call, user, recipe, batch ->
            val water = call.receiveForm<BrewWaterForm>().water.toRecipeWater()
            BatchRepository.updateWater(batch.id, user.id, water?.let { user.preferences.snapshot(it) })
            call.respondRedirect("/recipes/${recipe.no}/batches/${batch.no}/brew#water")
        }
    }

    post<BatchPackagedRes> { res ->
        withBatch(res.recipeNo, res.no, write = true) { call, user, recipe, batch ->
            if (batch.measuredFg == null) {
                call.respondRedirect("/recipes/${recipe.no}/batches/${batch.no}/edit?packageToday=true")
            } else {
                BatchRepository.markPackaged(batch.id, user.id, LocalDate.now())
                call.respondRedirect("/recipes/${recipe.no}/batches/${batch.no}")
            }
        }
    }

    post<BatchDeleteRes> { res ->
        withBatch(res.recipeNo, res.no, write = true) { call, user, recipe, batch ->
            BatchRepository.delete(batch.id, user.id)
            call.respondRedirect("/batches")
        }
    }
}
