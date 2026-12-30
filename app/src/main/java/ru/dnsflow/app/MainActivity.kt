package ru.dnsflow.app

import kotlinx.coroutines.launch
import ru.dnsflow.app.data.Repo
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import ru.dnsflow.app.picker.PickerState
import ru.dnsflow.app.picker.WhereOverlayService
import ru.dnsflow.app.recover.RecoverScreen
import ru.dnsflow.app.ui.AppTheme
import ru.dnsflow.app.ui.CellsScreen
import ru.dnsflow.app.ui.HistoryScreen
import ru.dnsflow.app.ui.HomeScreen
import ru.dnsflow.app.ui.PickerScreen
import ru.dnsflow.app.ui.TransitDetailScreen
import ru.dnsflow.app.ui.TransitListsScreen
import ru.dnsflow.app.ui.WhatsNewOnUpdate
import ru.dnsflow.app.ui.JoinScreen
import ru.dnsflow.app.data.ProblemFilter
import ru.dnsflow.app.ui.PROBLEMS_LATEST
import ru.dnsflow.app.ui.ProblemsScreen
import ru.dnsflow.app.ui.ReceiveScreen
import ru.dnsflow.app.ui.ReviewScope
import ru.dnsflow.app.ui.ReviewScreen
import ru.dnsflow.app.ui.SessionScreen
import ru.dnsflow.app.ui.SettingsScreen

class MainActivity : ComponentActivity() {
    private val pendingCellsTarget = mutableStateOf<Pair<String, String>?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PickerState.init(this)
        // Fresh app launch restores the default-on "Где?" button if permissions are granted.
        if (savedInstanceState == null) PickerState.setWhereDismissedForRun(false)
        WhereOverlayService.sync(this)
        handleIncomingIntent(intent)
        enableEdgeToEdge()
        setContent {
            AppTheme {
                val nav = rememberNavController()
                val back: () -> Unit = { nav.popBackStack() }
                val target by pendingCellsTarget
                LaunchedEffect(target) {
                    val t = target ?: return@LaunchedEffect
                    pendingCellsTarget.value = null
                    nav.navigate("cells?code=${Uri.encode(t.first)}&name=${Uri.encode(t.second)}")
                }
                NavHost(nav, startDestination = "home") {
                    composable("home") {
                        WhatsNewOnUpdate()
                        HomeScreen(
                            openReceive = { id -> nav.navigate("receive/$id") },
                            openReview = { id -> nav.navigate("review/$id") },
                            openJoin = { nav.navigate("join") },
                            openCells = { nav.navigate("cells") },
                            openPicker = { nav.navigate("picker") },
                            openTransits = { nav.navigate("transits") },
                            openHistory = { nav.navigate("history") },
                            openProblems = { nav.navigate("problems") },
                            openSettings = { nav.navigate("settings") },
                        )
                    }
                    composable(
                        "cells?code={code}&name={name}",
                        listOf(
                            navArgument("code") { type = NavType.StringType; defaultValue = "" },
                            navArgument("name") { type = NavType.StringType; defaultValue = "" },
                        ),
                    ) {
                        CellsScreen(
                            initialCode = it.arguments?.getString("code").orEmpty(),
                            initialName = it.arguments?.getString("name").orEmpty(),
                            onBack = back,
                        )
                    }
                    composable("picker") {
                        PickerScreen(onBack = back)
                    }
                    composable("transits") {
                        TransitListsScreen(onBack = back, openList = { id -> nav.navigate("transit/$id") })
                    }
                    composable("transit/{lid}", listOf(navArgument("lid") { type = NavType.LongType })) {
                        TransitDetailScreen(listId = it.arguments!!.getLong("lid"), onBack = back)
                    }
                    composable("join?from={from}", listOf(navArgument("from") { type = NavType.LongType; defaultValue = -1L })) {
                        val from = it.arguments!!.getLong("from").takeIf { id -> id > 0 }
                        JoinScreen(from, onBack = back, joined = { id -> nav.navigate("receive/$id") { popUpTo("home") } })
                    }
                    composable("receive/{sid}", listOf(navArgument("sid") { type = NavType.LongType })) {
                        val sid = it.arguments!!.getLong("sid")
                        val handle = it.savedStateHandle
                        val recovered by handle.getStateFlow("recovered", -1L).collectAsState()
                        ReceiveScreen(
                            sessionId = sid,
                            recoveredPlaceId = recovered,
                            onRecoveredHandled = { handle["recovered"] = -1L },
                            openDamaged = { nav.navigate("damaged/$sid") },
                            onBack = back,
                            openReview = { nav.navigate("review/$sid") { popUpTo("home") } },
                            openJoin = { id -> nav.navigate("join?from=$id") },
                        )
                    }
                    // part: -1 = this phone's part of a split check (all if not split), 0 = all places.
                    // problems: only the unresolved problem places; sid 0 then means every acceptance.
                    composable(
                        "review/{sid}?placeId={pid}&part={part}&problems={problems}",
                        listOf(
                            navArgument("sid") { type = NavType.LongType },
                            navArgument("pid") { type = NavType.LongType; defaultValue = -1L },
                            navArgument("part") { type = NavType.IntType; defaultValue = -1 },
                            navArgument("problems") { type = NavType.BoolType; defaultValue = false },
                        ),
                    ) {
                        val args = it.arguments!!
                        val sid = args.getLong("sid")
                        ReviewScreen(
                            scope = if (args.getBoolean("problems")) ReviewScope.Problems(sid.takeIf { id -> id != ProblemFilter.ALL_ACCEPTANCES })
                            else ReviewScope.Acceptance(sid),
                            startPlaceId = args.getLong("pid"),
                            part = args.getInt("part"),
                            onBack = back,
                            openProblems = { id -> nav.navigate("problems?sid=$id") { popUpTo("home") } },
                            // A box found after "Готово": back to scanning the same acceptance.
                            openReceive = { id -> App.instance.scope.launch { Repo.reopenSession(id) }; nav.navigate("receive/$id") },
                        )
                    }
                    composable("damaged/{sid}", listOf(navArgument("sid") { type = NavType.LongType })) {
                        RecoverScreen(
                            sessionId = it.arguments!!.getLong("sid"),
                            onBack = back,
                            onAdded = { id ->
                                nav.previousBackStackEntry?.savedStateHandle?.set("recovered", id)
                                nav.popBackStack()
                            },
                        )
                    }
                    composable("history") {
                        HistoryScreen(onBack = back, openSession = { id, q -> nav.navigate("session/$id?q=${Uri.encode(q)}") })
                    }
                    // q: search to start with, e.g. the cargo-place number the history was searched by.
                    composable(
                        "session/{sid}?q={q}",
                        listOf(
                            navArgument("sid") { type = NavType.LongType },
                            navArgument("q") { type = NavType.StringType; defaultValue = "" },
                        ),
                    ) {
                        val sid = it.arguments!!.getLong("sid")
                        SessionScreen(
                            sessionId = sid,
                            initialQuery = it.arguments!!.getString("q").orEmpty(),
                            onBack = back,
                            openReview = { pid, part -> nav.navigate("review/$sid?placeId=$pid&part=$part") },
                            openReceive = { nav.navigate("receive/$sid") },
                            openJoin = { id -> nav.navigate("join?from=$id") },
                        )
                    }
                    // sid: acceptance to show first; by default the latest one.
                    composable(
                        "problems?sid={sid}",
                        listOf(navArgument("sid") { type = NavType.LongType; defaultValue = PROBLEMS_LATEST }),
                    ) {
                        ProblemsScreen(
                            initialSessionId = it.arguments!!.getLong("sid"),
                            onBack = back,
                            openReview = { sid, pid -> nav.navigate("review/$sid?placeId=$pid&part=0") },
                            reviewProblems = { sid -> nav.navigate("review/$sid?part=0&problems=true") },
                        )
                    }
                    composable("settings") { SettingsScreen(onBack = back) }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val multi = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInMultiWindowMode
        PickerState.setMainActivityVisible(!multi)
        if (!multi) {
            // Returning from Веб-база to our own app must hide "Где?" immediately even if the ROM skips window events.
            PickerState.setWebSalesActive(false)
            PickerState.setDetectedProduct(null)
        }
        WhereOverlayService.sync(this)
    }

    override fun onPause() {
        PickerState.setMainActivityVisible(false)
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val code = intent?.getStringExtra(WhereOverlayService.EXTRA_OPEN_CELLS_CODE) ?: return
        val name = intent.getStringExtra(WhereOverlayService.EXTRA_OPEN_CELLS_NAME).orEmpty()
        intent.removeExtra(WhereOverlayService.EXTRA_OPEN_CELLS_CODE)
        intent.removeExtra(WhereOverlayService.EXTRA_OPEN_CELLS_NAME)
        pendingCellsTarget.value = code to name
    }
}
