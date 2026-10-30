package com.david.radioonline

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.david.radioonline.ui.RadioApp
import com.david.radioonline.ui.RadioModel

class MainActivity : ComponentActivity() {
    private lateinit var model: RadioModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        com.david.radioonline.update.UpdateWorker.schedule(this)
        model = RadioModel(this)
        setContent { RadioApp(model) }
    }

    override fun onStart() { super.onStart(); model.connect() }
    // Back from Settings after allowing installs: an update that was stopped there is tried again (once a day otherwise).
    override fun onResume() { super.onResume(); com.david.radioonline.update.Updater.checkInBackground(this) }
    override fun onStop() { model.disconnect(); super.onStop() }
}
