package uk.beertool.web

import io.ktor.http.HttpHeaders
import io.ktor.server.application.ApplicationCall
import io.ktor.server.html.respondHtml
import io.ktor.server.plugins.origin
import io.ktor.server.resources.get
import io.ktor.server.resources.post
import io.ktor.server.response.header
import io.ktor.server.response.respondRedirect
import io.ktor.server.routing.Route
import kotlinx.html.*
import kotlinx.serialization.Serializable
import uk.beertool.brewing.WaterProfile
import uk.beertool.brewhouse.BREWHOUSE_PATH
import uk.beertool.brewhouse.Brewhouse
import uk.beertool.brewhouse.BrewhouseKeyRepository
import uk.beertool.brewhouse.Status
import uk.beertool.common.asPercent
import uk.beertool.common.fmt
import uk.beertool.common.publicUrl
import uk.beertool.common.shortDate
import uk.beertool.common.systemEnv
import uk.beertool.mcp.ApiToken
import uk.beertool.mcp.ApiTokenRepository
import uk.beertool.mcp.MCP_PATH
import uk.beertool.mcp.Mcp
import uk.beertool.oauth.OAuthStore
import uk.beertool.recipe.MashStep
import uk.beertool.telegram.Telegram
import uk.beertool.telegram.TelegramLinkRepository
import uk.beertool.user.BrewerPreferences
import uk.beertool.user.User
import uk.beertool.user.UserRepository
import uk.beertool.user.WaterSource
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@Serializable
data class SettingsForm(
    @Serializable(with = BlankAsNullDouble::class) val preBoilVolumeL: Double? = null,
    @Serializable(with = BlankAsNullDouble::class) val boilOffL: Double? = null,
    @Serializable(with = BlankAsNullDouble::class) val kettleRetentionL: Double? = null,
    @Serializable(with = BlankAsNullDouble::class) val efficiency: Double? = null,
    @Serializable(with = BlankAsNullInt::class) val boilTimeMin: Int? = null,
    @Serializable(with = BlankAsNullDouble::class) val whirlpoolTempC: Double? = null,
    @Serializable(with = BlankAsNullInt::class) val coolingTimeMin: Int? = null,
    @Serializable(with = BlankAsNullDouble::class) val mashThicknessLPerKg: Double? = null,
    @Serializable(with = BlankAsNullDouble::class) val grainAbsorptionLPerKg: Double? = null,
    val mashSteps: List<MashStepRow> = emptyList(),
    val waterSources: List<WaterSourceRow> = emptyList(),
)

@Serializable
data class WaterSourceRow(
    val name: String = "",
    @Serializable(with = BlankAsNullDouble::class) val calcium: Double? = null,
    @Serializable(with = BlankAsNullDouble::class) val magnesium: Double? = null,
    @Serializable(with = BlankAsNullDouble::class) val sodium: Double? = null,
    @Serializable(with = BlankAsNullDouble::class) val chloride: Double? = null,
    @Serializable(with = BlankAsNullDouble::class) val sulphate: Double? = null,
    @Serializable(with = BlankAsNullDouble::class) val bicarbonate: Double? = null,
)

private fun WaterSourceRow.toWaterSource() = WaterSource(
    name = name.trim(),
    profile = WaterProfile(
        calcium = calcium.within("$name calcium", ION_PPM) ?: 0.0,
        magnesium = magnesium.within("$name magnesium", ION_PPM) ?: 0.0,
        sodium = sodium.within("$name sodium", ION_PPM) ?: 0.0,
        chloride = chloride.within("$name chloride", ION_PPM) ?: 0.0,
        sulphate = sulphate.within("$name sulphate", ION_PPM) ?: 0.0,
        bicarbonate = bicarbonate.within("$name bicarbonate", ION_PPM) ?: 0.0,
    ),
)

fun SettingsForm.toPreferences(current: BrewerPreferences) = current.copy(
    preBoilVolumeL = preBoilVolumeL.within("Pre-boil volume", VOLUME_L) ?: current.preBoilVolumeL,
    boilOffL = boilOffL.within("Boil-off", LOSS_L) ?: current.boilOffL,
    kettleRetentionL = kettleRetentionL.within("Kettle loss", LOSS_L) ?: current.kettleRetentionL,
    efficiency = efficiency.within("Efficiency", PERCENT)?.let(::percentToFraction) ?: current.efficiency,
    boilTimeMin = boilTimeMin.within("Boil time", MINUTES) ?: current.boilTimeMin,
    whirlpoolTempC = whirlpoolTempC.within("Whirlpool temperature", TEMP_C) ?: current.whirlpoolTempC,
    coolingTimeMin = coolingTimeMin.within("Cooling time", MINUTES) ?: current.coolingTimeMin,
    mashThicknessLPerKg = mashThicknessLPerKg.within("Mash thickness", L_PER_KG) ?: current.mashThicknessLPerKg,
    grainAbsorptionLPerKg = grainAbsorptionLPerKg.within("Grain absorption", L_PER_KG) ?: current.grainAbsorptionLPerKg,
    mashSteps = mashSteps.toMashSteps(),
    waterSources = waterSources.filter { it.name.isNotBlank() }.map { it.toWaterSource() }.distinctBy { it.name },
).also {
    if (it.fermenterVolumeL < VOLUME_L.start) throw InvalidInput("Boil-off and kettle loss leave nothing for the fermenter. Raise the pre-boil volume.")
}

fun Route.settingsRoutes() {
    get<Settings> { res ->
        withUser(write = true) { call, user ->
            call.respondHtml { settingsPage(user, saved = res.saved) }
        }
    }

    get<SettingsConnections> {
        withUser(write = true) { call, user ->
            if (!hasConnections()) return@withUser call.respondRedirect("/settings")
            call.respondHtml { connectionsPage(user, call.publicBase()) }
        }
    }

    post<Settings> {
        withUser(write = true) { call, user ->
            val updated = call.receiveForm<SettingsForm>().toPreferences(user.preferences)
            UserRepository.updatePreferences(user.id, updated)
            call.respondRedirect("/settings?saved=true")
        }
    }

    post<SettingsTokens> {
        withUser(write = true) { call, user ->
            if (!Mcp.tokensEnabled) return@withUser call.respondRedirect(CONNECTIONS)
            val name = call.receiveForm<TokenForm>().name.trim().ifBlank { "Access token" }.take(80)
            val token = ApiTokenRepository.create(user.id, name)
            call.response.header(HttpHeaders.CacheControl, "no-store")
            call.respondHtml { connectionsPage(user, call.publicBase(), NewToken(name, token)) }
        }
    }

    post<SettingsBrewhouseKey> {
        withUser(write = true) { call, user ->
            if (!Brewhouse.enabled) return@withUser call.respondRedirect(CONNECTIONS)
            val key = BrewhouseKeyRepository.issue(user.id)
            call.response.header(HttpHeaders.CacheControl, "no-store")
            call.respondHtml { connectionsPage(user, call.publicBase(), newBrewhouseKey = key) }
        }
    }

    post<SettingsBrewhouseKeyRevoke> {
        withUser(write = true) { call, user ->
            BrewhouseKeyRepository.revoke(user.id)
            call.respondRedirect(CONNECTIONS)
        }
    }

    post<SettingsTokenRevoke> { res ->
        withUser(write = true) { call, user ->
            ApiTokenRepository.revoke(res.id, user.id)
            call.respondRedirect(CONNECTIONS)
        }
    }

    post<SettingsAppRevoke> { res ->
        withUser(write = true) { call, user ->
            OAuthStore.revokeGrant(res.id, user.id)
            call.respondRedirect(CONNECTIONS)
        }
    }

    post<SettingsTelegram> {
        withUser(write = true) { call, user ->
            val bot = Telegram.botUsername
            if (bot == null) call.respondRedirect(CONNECTIONS)
            else call.respondRedirect("https://t.me/$bot?start=${TelegramLinkRepository.issueToken(user.id)}")
        }
    }

    post<SettingsTelegramUnlink> {
        withUser(write = true) { call, user ->
            TelegramLinkRepository.unlinkUser(user.id)
            call.respondRedirect(CONNECTIONS)
        }
    }
}

data class NewToken(val name: String, val token: String)

@Serializable
data class TokenForm(val name: String = "")

private const val CONNECTIONS = "/settings/connections"

private fun hasConnections() = Telegram.enabled || Mcp.enabled || Brewhouse.enabled

private fun FlowContent.settingsHead(current: String) {
    h1 { +"Settings" }
    if (!hasConnections()) return
    nav("subnav") {
        listOf("/settings" to "Brewing", CONNECTIONS to "Connections").forEach { (href, label) ->
            a(href = href, classes = if (href == current) "current" else null) { +label }
        }
    }
}

fun HTML.connectionsPage(user: User, base: String, newToken: NewToken? = null, newBrewhouseKey: String? = null) {
    page("Connections", user) {
        settingsHead(CONNECTIONS)
        if (Telegram.enabled) telegramSection(user)
        if (Mcp.enabled) assistantSection(user, base + MCP_PATH, newToken)
        Brewhouse.service?.let { brewhouseSection(user, it.status(user), base + BREWHOUSE_PATH, newBrewhouseKey) }
        js("settings.js")
    }
}

fun HTML.settingsPage(user: User, saved: Boolean) {
    val prefs = user.preferences
    page("Settings", user) {
        settingsHead("/settings")

        form(action = "/settings", method = FormMethod.post) {
            id = "settings-form"
            sectionHead("Your kit")
            fieldGrid(columns = 3) {
                field("Pre-boil (L)") {
                    numberInput(name = "preBoilVolumeL") {
                        value = prefs.preBoilVolumeL.toString(); numAttrs("0.5")
                    }
                }
                field("Boil-off (L)") {
                    numberInput(name = "boilOffL") { value = prefs.boilOffL.toString(); numAttrs("0.5") }
                }
                field("Kettle loss (L)") {
                    numberInput(name = "kettleRetentionL") {
                        value = prefs.kettleRetentionL.toString(); numAttrs("0.5")
                    }
                }
            }

            div("stats derived") {
                statTile("Post-boil", fmt(prefs.postBoilVolumeL, 1), "L", valueId = "d-post")
                statTile("Fermenter", fmt(prefs.fermenterVolumeL, 1), "L", valueId = "d-ferm")
            }

            sectionHead("Your brew day")
            fieldGrid(columns = 2) {
                field("Efficiency (%)") {
                    numberInput(name = "efficiency") {
                        value = fmt(prefs.efficiency.asPercent(), 0); numAttrs("1", max = "100")
                    }
                }
                field("Boil (min)") {
                    numberInput(name = "boilTimeMin") { value = prefs.boilTimeMin.toString(); numAttrs("1") }
                }
            }

            sectionHead("Whirlpool")
            fieldGrid(columns = 2) {
                field("Hops in at (°C)") {
                    numberInput(name = "whirlpoolTempC") { value = fmt(prefs.whirlpoolTempC, 0); numAttrs("1", max = "100") }
                }
                field("Chill to pitching (min)") {
                    numberInput(name = "coolingTimeMin") { value = prefs.coolingTimeMin.toString(); numAttrs("1") }
                }
            }

            sectionHead("Mash water")
            fieldGrid(columns = 2) {
                field("Mash thickness (L/kg)") {
                    numberInput(name = "mashThicknessLPerKg") {
                        value = fmt(prefs.mashThicknessLPerKg, 1); numAttrs("0.1")
                    }
                }
                field("Grain absorption (L/kg)") {
                    numberInput(name = "grainAbsorptionLPerKg") {
                        value = fmt(prefs.grainAbsorptionLPerKg, 1); numAttrs("0.1")
                    }
                }
            }

            sectionHead("Default mash") {
                addButton("Add rest", "rowAdd('sm')")
            }
            table("mash") {
                thead { tr { head("Rest", "c-name"); numHead("Temp", "°C"); numHead("Time", "min"); actionSlot() } }
                tbody { id = "sm-body"; prefs.mashSteps.forEachIndexed { i, m -> mashPrefRow(i, m) } }
            }

            sectionHead("Water sources") {
                addButton("Add water", "rowAdd('ws')")
            }
            scrollTable("water-sources") {
                thead {
                    tr {
                        head("Name", "c-name")
                        WATER_IONS.forEach { numHead(it.label, "mg/L") }
                        actionSlot()
                    }
                }
                tbody { id = "ws-body"; prefs.waterSources.forEachIndexed { i, w -> waterSourceRow(i, w) } }
            }

            actionBar {
                submitInput(classes = "btn primary") { value = "Save preferences" }
                btnLink("/recipes", "Cancel", Icon.BACK)
                if (saved) span("saved-note") { id = "saved-note"; +"Saved ✓" }
            }
        }

        prototypeRow("sm") { mashPrefRow(0, null) }
        prototypeRow("ws") { waterSourceRow(0, null) }

        js("settings.js")
        js("ui.js")
    }
}

private fun FlowContent.telegramSection(user: User) {
    sectionHead("Telegram")
    if (TelegramLinkRepository.findByUser(user.id) == null) {
        actionBar { btnPost("/settings/telegram", "Connect Telegram", Icon.PLUS) }
    } else {
        ul("conn-list") {
            connRow("@${Telegram.botUsername}", "connected") {
                deleteButton("/settings/telegram/unlink", "Disconnect Telegram? You can connect again any time.")
            }
        }
    }
}

private fun UL.connRow(name: String, meta: String, action: DIV.() -> Unit) {
    li {
        div("what") {
            div { +name }
            div("meta") { +meta }
        }
        div { action() }
    }
}

private fun usage(created: Instant, lastUsed: Instant?): String {
    val today = LocalDate.now()
    fun day(at: Instant) = at.atZone(ZoneId.systemDefault()).toLocalDate().let { if (it == today) "today" else shortDate(it, today) }
    return "connected ${day(created)} · " + (lastUsed?.let { "last used ${day(it)}" } ?: "not used yet")
}

// PUBLIC_URL is read directly too, as the brewhouse can be on while MCP, which otherwise holds it, is off.
private fun ApplicationCall.publicBase() = Mcp.publicUrl ?: systemEnv.publicUrl() ?: request.origin.let { o ->
    val port = if (o.serverPort == 80 || o.serverPort == 443) "" else ":${o.serverPort}"
    "${o.scheme}://${o.serverHost}$port"
}

private fun FlowContent.assistantSection(user: User, endpoint: String, newToken: NewToken?) {
    sectionHead("AI assistant")
    div("stack") {
        field("Server URL") { code("token") { +endpoint } }
        if (Mcp.oauthEnabled) connectedApps(user, endpoint)
    }
    val tokens = ApiTokenRepository.listByUser(user.id)
    if (Mcp.tokensEnabled || tokens.isNotEmpty()) accessTokens(tokens, endpoint, newToken)
}

private fun FlowContent.brewhouseSection(user: User, status: Status, apiUrl: String, newKey: String?) {
    val key = BrewhouseKeyRepository.find(user.id)
    sectionHead("Brewhouse")
    div("stack") {
        field("Status") {
            p {
                when {
                    status.online -> +("Online" + (status.report?.software?.let { " · $it" } ?: ""))
                    status.lastSeenAt != null -> { +"Offline · last seen "; localTime(status.lastSeenAt) }
                    key != null -> +"Waiting for the controller to sync"
                    else -> +"Not connected"
                }
            }
        }
        field("API URL") { code("token") { +apiUrl } }
    }
    newKey?.let {
        div("token-box") {
            attributes["data-shown-at"] = CONNECTIONS
            p { strong { +"Copy the brewhouse key now." }; +" It won't be shown again. Enter it in the controller with the API URL above." }
            code("token") { +it }
        }
    }
    if (key != null) {
        ul("conn-list") {
            connRow("Brewhouse key", usage(key.createdAt, key.lastUsedAt)) {
                deleteButton("/settings/brewhouse/key/revoke", "Disconnect the brewhouse? Its key stops working at once.")
            }
        }
    }
    form(action = "/settings/brewhouse/key", method = FormMethod.post, classes = "inline-form") {
        if (key != null) attributes["onsubmit"] = "return confirm('Make a new key? The brewhouse stops syncing until you enter it there.')"
        submitInput(classes = "btn") { value = if (key == null) "Connect a brewhouse" else "Make a new key" }
    }
}

// Shown in the brewer's own timezone by settings.js; the server's rendering is only the fallback.
private fun FlowContent.localTime(at: Instant) {
    time {
        attributes["datetime"] = at.toString()
        attributes["data-local"] = ""
        +at.atZone(ZoneId.systemDefault()).let { "${shortDate(it.toLocalDate(), LocalDate.now())} ${"%02d:%02d".format(it.hour, it.minute)}" }
    }
}

private fun FlowContent.connectedApps(user: User, endpoint: String) {
    field("Claude or ChatGPT") { p { +"Add the server URL as a custom connector, then approve the connection here." } }
    field("Claude Code") { code("token") { +"claude mcp add --transport http beertool $endpoint" } }
    field("Connected apps") {
        val apps = OAuthStore.listGrants(user.id)
        if (apps.isEmpty()) p("muted") { +"No apps connected yet." }
        else ul("conn-list") {
            apps.forEach { g ->
                connRow(g.clientName, usage(g.createdAt, g.lastUsedAt)) {
                    deleteButton("/settings/apps/${g.id}/revoke", "Disconnect ${g.clientName}? It will need your approval to connect again.")
                }
            }
        }
    }
}

// Tokens left over from before they were switched off would work again if switched back on, so they stay revocable.
private fun FlowContent.accessTokens(tokens: List<ApiToken>, endpoint: String, newToken: NewToken?) {
    sectionHead("Personal tokens")
    if (!Mcp.tokensEnabled) p("muted") { +"Personal tokens are switched off on this server, so these don't work." }
    newToken?.let {
        div("token-box") {
            attributes["data-shown-at"] = CONNECTIONS
            p { strong { +"Copy the token for “${it.name}” now." }; +" It won't be shown again." }
            code("token") { +it.token }
            p("muted") { +"To connect Claude Code with it:" }
            code("token") { +"claude mcp add --transport http beertool $endpoint --header \"Authorization: Bearer ${it.token}\"" }
        }
    }
    if (tokens.isNotEmpty()) {
        ul("conn-list") {
            tokens.forEach { t ->
                connRow(t.name, usage(t.createdAt, t.lastUsedAt)) {
                    deleteButton("/settings/tokens/${t.id}/revoke", "Revoke “${t.name}”? Anything using it will lose access.")
                }
            }
        }
    }
    if (!Mcp.tokensEnabled) return
    form(action = "/settings/tokens", method = FormMethod.post, classes = "inline-form") {
        field("New token name") { textInput(name = "name") { placeholder = "e.g. Claude Code on my laptop" } }
        submitInput(classes = "btn") { value = "Create token" }
    }
}

private fun TBODY.mashPrefRow(i: Int, step: MashStep?) {
    tr {
        td("c-name") {}
        td("num") { numberInput(name = "mashSteps.$i.tempC") { value = step?.tempC?.toString() ?: ""; numAttrs("0.5") } }
        td("num") { numberInput(name = "mashSteps.$i.timeMin") { value = step?.timeMin?.toString() ?: ""; numAttrs("1") } }
        td("right") { rowRemoveButton("rowRemove(this)", "Remove rest") }
    }
}

private fun TBODY.waterSourceRow(i: Int, source: WaterSource?) {
    tr {
        td("c-name") { textInput(name = "waterSources.$i.name") { value = source?.name ?: ""; placeholder = "e.g. Tap" } }
        WATER_IONS.forEach { ion ->
            td("num") {
                attributes["data-label"] = ion.label
                numberInput(name = "waterSources.$i.${ion.field}") {
                    value = source?.profile?.let { fmt(ion.of(it), 1) } ?: ""; numAttrs("0.1")
                }
            }
        }
        td("right") { rowRemoveButton("rowRemove(this)", "Remove water") }
    }
}
