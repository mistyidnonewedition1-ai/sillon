package app.localtune

import android.content.Context

object NativeInit {
    init { System.loadLibrary("musiccore") }
    external fun init(context: Context)
}
