package app.dbrowse

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import app.dbrowse.ui.DBrowseTheme
import app.dbrowse.ui.MainScreen

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Destructive actions: ignore taps while another window is drawn on top (tapjacking).
        window.decorView.filterTouchesWhenObscured = true
        setContent {
            DBrowseTheme {
                MainScreen(viewModel)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Picks up uninstalls done in the system dialog and Shizuku state changes.
        viewModel.shizuku.refresh()
        viewModel.refresh()
    }
}
