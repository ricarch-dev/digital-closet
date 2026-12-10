package dev.digitalcloset.app

import android.os.Bundle
import android.content.pm.ApplicationInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.Button
import androidx.compose.material.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.digitalcloset.shared.ClosetApp
import java.util.concurrent.Executors

internal enum class DevelopmentTarget { EMULATOR, USB_PHONE }

internal fun developmentApiUrl(target: DevelopmentTarget): String = when (target) {
    DevelopmentTarget.EMULATOR -> "http://10.0.2.2:8080"
    DevelopmentTarget.USB_PHONE -> "http://127.0.0.1:8080"
}

class MainActivity : ComponentActivity() {
    private val executor = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) {
            setContent { ClosetApp() }
        } else {
            setContent {
                var target by remember { mutableStateOf<DevelopmentTarget?>(null) }
                if (target == null) {
                    Column(
                        Modifier.fillMaxSize().padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text("Choose a local development connection")
                        Button(onClick = { target = DevelopmentTarget.EMULATOR }) {
                            Text("Android emulator")
                        }
                        Button(onClick = { target = DevelopmentTarget.USB_PHONE }) {
                            Text("USB-connected phone")
                        }
                        Text("For a USB phone, start the API on your computer and run adb reverse tcp:8080 tcp:8080.")
                    }
                } else {
                    val api = remember(target) { ClosetApi(developmentApiUrl(target!!)) }
                    ConnectedClosetApp(api, contentResolver, executor)
                }
            }
        }
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }
}
