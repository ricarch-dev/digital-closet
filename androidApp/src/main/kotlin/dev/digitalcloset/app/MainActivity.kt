package dev.digitalcloset.app

import android.os.Bundle
import android.content.pm.ApplicationInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.OutlinedButton
import androidx.compose.material.Button
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.digitalcloset.shared.ClosetApp
import dev.digitalcloset.shared.AppStrings
import dev.digitalcloset.shared.LocalAppStrings
import dev.digitalcloset.shared.UiText
import java.util.concurrent.Executors
import java.util.concurrent.ExecutorService

internal enum class DevelopmentTarget { EMULATOR, USB_PHONE }

internal fun developmentApiUrl(target: DevelopmentTarget): String = when (target) {
    DevelopmentTarget.EMULATOR -> "http://10.0.2.2:8080"
    DevelopmentTarget.USB_PHONE -> "http://127.0.0.1:8080"
}

class MainActivity : ComponentActivity() {
    private val executor = Executors.newSingleThreadExecutor()
    private val photoExecutor = Executors.newFixedThreadPool(2)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val store = remember { languagePreferenceStore(this) }
            var preference by remember { mutableStateOf(store.load()) }
            var showSettings by remember { mutableStateOf(false) }
            val systemLanguage = LocalConfiguration.current.locales[0].toLanguageTag()
            val strings = AppStrings(preference.resolve(systemLanguage))
            CompositionLocalProvider(LocalAppStrings provides strings) {
                Column(Modifier.fillMaxSize().statusBarsPadding()) {
                    OutlinedButton(
                        onClick = { showSettings = !showSettings },
                        modifier = Modifier.padding(horizontal = 24.dp),
                    ) {
                        Text(strings[if (showSettings) UiText.CLOSE else UiText.SETTINGS])
                    }
                    if (showSettings) {
                        LanguageSettings(preference) {
                            store.save(it)
                            preference = it
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) {
                            ClosetApp()
                        } else {
                            DevelopmentApp(executor, photoExecutor)
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        executor.shutdownNow()
        photoExecutor.shutdownNow()
        super.onDestroy()
    }
}

@Composable
private fun DevelopmentApp(executor: ExecutorService, photoExecutor: ExecutorService) {
    val strings = LocalAppStrings.current
    val resolver = LocalContext.current.contentResolver
    var target by remember { mutableStateOf<DevelopmentTarget?>(null) }
    if (target == null) {
        Column(
            Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(strings[UiText.CONNECTION])
            Button(onClick = { target = DevelopmentTarget.EMULATOR }) {
                Text(strings[UiText.EMULATOR])
            }
            Button(onClick = { target = DevelopmentTarget.USB_PHONE }) {
                Text(strings[UiText.USB_PHONE])
            }
            Text(strings[UiText.USB_HELP])
        }
    } else {
        val api = remember(target) { ClosetApi(developmentApiUrl(target!!)) }
        ConnectedClosetApp(api, resolver, executor, photoExecutor)
    }
}
