package io.github.gernalix.sonda

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.github.gernalix.sonda.ui.SondaScreen
import io.github.gernalix.sonda.ui.SondaTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku

class MainActivity : ComponentActivity() {
    private val model by viewModels<SondaModel>()
    private val binder = Shizuku.OnBinderReceivedListener { model.refreshLive() }
    private val dead = Shizuku.OnBinderDeadListener { model.refreshLive() }
    private val permission = Shizuku.OnRequestPermissionResultListener { _, _ -> model.reload() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Shizuku.addBinderReceivedListenerSticky(binder)
        Shizuku.addBinderDeadListener(dead)
        Shizuku.addRequestPermissionResultListener(permission)
        setContent { SondaTheme { SondaScreen(model) } }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                model.resume()
                while (isActive) {
                    delay(15_000)
                    model.refreshLive()
                }
            }
        }
    }

    override fun onDestroy() {
        Shizuku.removeBinderReceivedListener(binder)
        Shizuku.removeBinderDeadListener(dead)
        Shizuku.removeRequestPermissionResultListener(permission)
        super.onDestroy()
    }
}
