package app.doorstop

import android.app.Application
import android.content.Context
import app.doorstop.data.GateRepository

class DoorstopApp : Application() {
    val repository by lazy { GateRepository(this) }
}

val Context.repository: GateRepository get() = (applicationContext as DoorstopApp).repository
