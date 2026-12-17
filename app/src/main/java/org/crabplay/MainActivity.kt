package org.crabplay

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.content.IntentCompat
import org.crabplay.ui.CrabPlay

class MainActivity : ComponentActivity() {
    private val model by viewModels<LibraryModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(getColor(R.color.background)),
        )
        if (savedInstanceState == null) {
            receive(intent)
            if (intent.action == Intent.ACTION_MAIN) model.offerLocalServer()
        }
        setContent { CrabPlay(model) }
    }

    override fun onResume() {
        super.onResume()
        model.refreshPlayerChoice()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    private fun receive(intent: Intent) {
        if (intent.action == org.crabplay.updates.OPEN_UPDATES) {
            model.navigate(Page.Updates)
            return
        }
        val uri = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                ?: intent.data
            else -> return
        }
        val text = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty().trim()
        val title = intent.getStringExtra("title").orEmpty().take(512)

        // Never read a file path supplied to an exported activity. The user confirms
        // the import and its destination before the server sees any shared content.
        model.beginImport(
            if (uri?.scheme == "content") {
                ImportDraft(uri = uri, title = title)
            } else {
                ImportDraft(link = uri?.toString() ?: text, title = title)
            }
        )
    }
}
