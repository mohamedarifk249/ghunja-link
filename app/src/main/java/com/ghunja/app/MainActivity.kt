package com.ghunja.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import kotlinx.coroutines.flow.update
import java.io.File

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
                if (Core.ui.value.sess != null) Core.toast("اطلع من الجلسة دي أول، وبعدها افتح الدعوة.")
                else Core.ui.update { it.copy(invite = code) }
            }
            Intent.ACTION_SEND -> {
                @Suppress("DEPRECATION")
                val file = i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                    ?.takeIf { it.scheme == "content" || !File(it.path.orEmpty()).canonicalPath.startsWith("/data/") } // never our own files
                val m = if (file != null) Films.inspect(file)?.let { Films.live(it) } else Links.media(i.getStringExtra(Intent.EXTRA_TEXT).orEmpty())
                when {
                    m == null -> Core.toast("ما عرفنا دا شنو. جرّب فيديو أو رابط يوتيوب أو ريل.")
                    Core.ui.value.sess != null -> Core.open(m)
                    else -> {
                        Core.ui.update { it.copy(shared = m) }
                        Core.toast("جاهز. افتح جلسة وبيشتغل طوالي.")
                    }
                }
            }
        }
    }
}

enum class Page { Home, Name, Join, Chats }

@Composable
private fun Root() {
    val ui by Core.ui.collectAsState()
    var page by rememberSaveable { mutableStateOf(Page.Home) }
    Box(Modifier.fillMaxSize().background(C0.white)) {
        when {
            ui.name.isEmpty() && ui.invite == null -> NameScreen(ui, null) {}
            ui.sess != null -> SessionScreen(ui)
            ui.invite != null || page == Page.Join -> JoinScreen(ui) {
                page = Page.Home
                Core.ui.update { it.copy(invite = null) }
            }
            page == Page.Name -> NameScreen(ui, { page = Page.Home }) { page = Page.Home }
            page == Page.Chats -> ChatsScreen { page = Page.Home }
            else -> HomeScreen(ui) { page = it }
        }
        if (ui.sess != null && page != Page.Home) page = Page.Home
        ui.toast?.let {
            Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding().padding(24.dp, 24.dp, 24.dp, 96.dp)) {
                Txt(it, T.label, Modifier.clip(RoundedCornerShape(24.dp)).background(C0.ink).padding(24.dp, 12.dp), color = C0.white, align = TextAlign.Center)
            }
        }
    }
}

/** Keeps the screen awake while [on]. */
fun ComponentActivity.awake(on: Boolean) {
    if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
}
