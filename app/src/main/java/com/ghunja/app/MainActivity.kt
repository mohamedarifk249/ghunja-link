package com.ghunja.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import java.io.File
import kotlinx.coroutines.flow.update

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) take(intent)
        setContent { CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) { Root() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        take(intent)
    }

    override fun onStart() {
        super.onStart()
        Core.setVisible(true)
    }

    override fun onStop() {
        Core.setVisible(false)
        super.onStop()
    }

    override fun onDestroy() {
        Insta.close() // its page belongs to this window
        super.onDestroy()
    }

    /** An invite link, or something shared from YouTube, Instagram or a browser. */
    private fun take(i: Intent?) {
        when (i?.action) {
            Intent.ACTION_VIEW -> Links.inviteCode(i.dataString)?.let { code ->
                if (Core.ui.value.snap?.code == code) return
                if (Core.ui.value.sess != null) Core.toast(me("اطلع من الجلسة دي أول، وبعدها افتح الدعوة.", "اطلعي من الجلسة دي أول، وبعدها افتحي الدعوة."))
                else Core.ui.update { it.copy(invite = code) }
            }
            Intent.ACTION_SEND -> {
                @Suppress("DEPRECATION")
                val file = i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                    ?.takeIf { it.scheme == "content" || !File(it.path.orEmpty()).canonicalPath.startsWith("/data/") } // never our own files
                val m = if (file != null) Films.inspect(file)?.let { Films.live(it) } else Links.media(i.getStringExtra(Intent.EXTRA_TEXT).orEmpty())
                when {
                    m == null -> Core.toast(me("ما عرفنا دا شنو. جرّب فيديو أو رابط يوتيوب أو ريل.", "ما عرفنا دا شنو. جرّبي فيديو أو رابط يوتيوب أو ريل."))
                    Core.ui.value.sess != null -> Core.open(m)
                    else -> {
                        Core.ui.update { it.copy(shared = m) }
                        Core.toast(me("جاهز. افتح جلسة وبيشتغل طوالي.", "جاهز. افتحي جلسة وبيشتغل طوالي."))
                    }
                }
            }
        }
    }
}

enum class Page { Home, Who, Join, Chats, Wishes, Welcome }

/** Everything that can fill the window, in the order one walks deeper into it. */
private enum class Place { Welcome, Who, Home, Wishes, Chats, Join, Session }

@Composable
private fun Root() {
    val ui by Core.ui.collectAsState()
    var page by rememberSaveable { mutableStateOf(Page.Home) }
    var greeted by rememberSaveable { mutableStateOf(Core.prefs.getBoolean("greeted", false)) }
    var known by rememberSaveable { mutableStateOf(Core.prefs.getBoolean("who", false) && ui.name.isNotEmpty()) }
    val home: () -> Unit = { page = Page.Home }
    val place = when {
        !greeted || page == Page.Welcome -> Place.Welcome
        !known || page == Page.Who -> Place.Who
        ui.sess != null -> Place.Session
        ui.invite != null || page == Page.Join -> Place.Join
        page == Page.Chats -> Place.Chats
        page == Page.Wishes -> Place.Wishes
        else -> Place.Home
    }
    LaunchedEffect(ui.sess?.token) { if (ui.sess != null && page != Page.Home) page = Page.Home }
    Box(Modifier.fillMaxSize().background(C0.white)) {
        AnimatedContent(
            place, Modifier.fillMaxSize(),
            transitionSpec = {
                val deeper = targetState > initialState
                val side = if (deeper) -1 else 1 // this app reads right to left, so forward is leftward
                when {
                    initialState == Place.Welcome || targetState == Place.Welcome -> fadeIn(tween(500)) togetherWith fadeOut(tween(300))
                    initialState == Place.Session -> fadeIn(tween(220)) togetherWith ExitTransition.None // its video surface goes at once
                    targetState == Place.Session -> (fadeIn(tween(260)) + scaleIn(tween(260), .96f)) togetherWith fadeOut(tween(160))
                    else -> (slideInHorizontally(tween(280)) { side * it / 6 } + fadeIn(tween(220))) togetherWith (slideOutHorizontally(tween(280)) { -side * it / 6 } + fadeOut(tween(160)))
                }
            }, label = "place",
        ) { at ->
            when (at) {
                Place.Welcome -> Welcome {
                    Core.prefs.edit().putBoolean("greeted", true).apply()
                    greeted = true
                    if (page == Page.Welcome) page = Page.Home
                }
                Place.Who -> WhoScreen(ui, if (known) home else null) {
                    Core.prefs.edit().putBoolean("who", true).apply()
                    known = true
                    if (page == Page.Who) page = Page.Home
                }
                Place.Session -> SessionScreen(ui)
                Place.Join -> JoinScreen(ui) {
                    page = Page.Home
                    Core.ui.update { it.copy(invite = null) }
                }
                Place.Chats -> ChatsScreen(home)
                Place.Wishes -> WishesScreen(home)
                Place.Home -> HomeScreen(ui) { page = it }
            }
        }
        var said by remember { mutableStateOf("") } // stays readable while it fades
        ui.toast?.let { said = it }
        Show(
            ui.toast != null, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding().padding(24.dp, 24.dp, 24.dp, 96.dp),
            enter = fadeIn() + slideInVertically { it / 2 }, exit = fadeOut() + slideOutVertically { it / 2 },
        ) {
            Txt(said, T.label, Modifier.clip(RoundedCornerShape(24.dp)).background(C0.ink).padding(24.dp, 12.dp), color = C0.white, align = TextAlign.Center)
        }
    }
}

/** Keeps the screen awake while [on]. */
fun ComponentActivity.awake(on: Boolean) {
    if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
}
