package app.lawnchair

import android.content.Context
import app.lawnchair.preferences2.PreferenceManager2
import com.patrykmichalik.opto.core.firstBlocking
import com.patrykmichalik.opto.core.setBlocking

/** Fork: hides several apps from the drawer at once (undo in the drawer's "hidden apps" list). */
object ForkHideApps {
    @JvmStatic
    fun hide(context: Context, componentKeys: Collection<String>) {
        val preference = PreferenceManager2.getInstance(context).hiddenApps
        preference.setBlocking(preference.firstBlocking() + componentKeys)
    }
}
