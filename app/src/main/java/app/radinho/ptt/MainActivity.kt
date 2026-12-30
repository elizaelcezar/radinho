package app.radinho.ptt

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import app.radinho.ptt.ui.RadinhoApp
import app.radinho.ptt.ui.RadinhoViewModel
import app.radinho.ptt.ui.theme.RadinhoTheme

class MainActivity : ComponentActivity() {
    private val viewModel: RadinhoViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent {
            RadinhoTheme {
                RadinhoApp(viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == ACTION_OPEN_CHANNEL) {
            viewModel.openChannelFromNotification()
        }
    }

    companion object {
        const val ACTION_OPEN_CHANNEL = "app.radinho.ptt.action.OPEN_CHANNEL"
    }
}
