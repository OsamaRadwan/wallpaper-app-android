package studio.offline.wallpaper

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle

import studio.offline.wallpaper.ui.WallpaperStudio

class MainActivity:ComponentActivity() {
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle=SystemBarStyle.light(0,0),navigationBarStyle=SystemBarStyle.light(0,0))
        setContent { WallpaperStudio() }
    }
    override fun onResume() {
        super.onResume()
        app.repo.task {
            app.repo.read()
            if(app.control.pending.value==null) app.control.verify()
            app.sources.refreshStale()
        }
    }
}
