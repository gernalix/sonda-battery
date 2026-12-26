package io.github.gernalix.sonda

import android.app.Application
import io.github.gernalix.sonda.data.Repository

class SondaApp : Application() {
    val repository by lazy { Repository(this) }
}
