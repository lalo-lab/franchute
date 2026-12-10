package com.franchute.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import com.franchute.app.ui.App

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        AppLog.init(this)   // antes que todo: así queda registrado cualquier fallo
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Pantalla encendida durante la clase
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
                AppLog.i("permiso", "Micrófono ${if (ok) "concedido" else "NEGADO"}")
                if (!ok) vm.notice = "Sin permiso de micrófono no puedo oírte. Actívalo en Ajustes → Apps → Franchute → Permisos."
            }.launch(Manifest.permission.RECORD_AUDIO)
        }
        setContent { App(vm) }
    }

    override fun onPause() {
        super.onPause()
        vm.saveProfile()
    }
}
