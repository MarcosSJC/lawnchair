package app.lawnchair

import android.app.AlertDialog
import android.content.Context
import android.widget.Toast
import app.lawnchair.data.folder.service.FolderService
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.preferences2.PreferenceManager2
import com.patrykmichalik.opto.core.firstBlocking
import com.patrykmichalik.opto.core.setBlocking
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Fork: actions on several apps selected in the drawer. */
object ForkDrawerActions {
    /** Hides the apps (undo in the drawer's "hidden apps" list). */
    @JvmStatic
    fun hide(context: Context, componentKeys: Collection<String>) {
        val preference = PreferenceManager2.getInstance(context).hiddenApps
        preference.setBlocking(preference.firstBlocking() + componentKeys)
    }

    /** Custom drawer folders are not shown in the categorized ("caddy") drawer style. */
    @JvmStatic
    fun supportsFolders(context: Context): Boolean = PreferenceManager.getInstance(context).drawerList.get()

    @JvmStatic
    fun addToFolder(context: Context, folderId: Int, componentKeys: List<String>) {
        MainScope().launch {
            FolderService.INSTANCE.get(context).addToFolder(folderId, componentKeys)
        }
    }

    /** Lists the drawer folders and puts the apps in the chosen one. */
    @JvmStatic
    @JvmOverloads
    fun pickFolder(context: Context, componentKeys: List<String>, onAdded: Runnable? = null) {
        if (!supportsFolders(context)) {
            toast(context, "Pastas só funcionam no estilo Padrão da gaveta")
            return
        }
        MainScope().launch {
            val byName = java.text.Collator.getInstance()
            val folders = FolderService.INSTANCE.get(context).getFoldersFlow().first()
                .sortedWith { a, b -> byName.compare(a.title, b.title) }
            if (folders.isEmpty()) {
                toast(context, "Ainda não há pastas na gaveta. Use Selecionar > Criar pasta.")
                return@launch
            }
            val names = folders.map { it.title.ifBlank { "Pasta" } }.toTypedArray()
            AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Adicionar à pasta")
                .setItems(names) { _, index ->
                    addToFolder(context, folders[index].id, componentKeys)
                    onAdded?.run()
                    toast(context, "Adicionado a ${names[index]}")
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }
    }

    @JvmStatic
    fun removeFromFolder(context: Context, folderId: Int, componentKeys: List<String>, left: Int) {
        MainScope().launch {
            FolderService.INSTANCE.get(context).removeFromFolder(folderId, componentKeys)
        }
        // A folder with a single app can be hidden by the drawer settings: say where it went.
        val note = if (left <= 1) ". A pasta com menos de 2 apps pode ficar oculta." else ""
        toast(context, "Removido da pasta$note")
    }

    @JvmStatic
    fun renameFolder(context: Context, folderId: Int, title: String) {
        MainScope().launch {
            FolderService.INSTANCE.get(context).renameFolderInfo(folderId, title)
        }
    }

    fun confirmDeleteFolder(context: Context, folderId: Int, title: CharSequence?) {
        val name = title?.toString()?.ifBlank { null } ?: "Pasta"
        AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setMessage("Remover a pasta \"$name\"? Os apps voltam para a gaveta.")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Remover") { _, _ ->
                MainScope().launch {
                    FolderService.INSTANCE.get(context).deleteFolderInfo(folderId)
                }
            }
            .show()
    }

    private fun toast(context: Context, text: String) {
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    }

    @JvmStatic
    fun createFolder(context: Context, title: String, componentKeys: List<String>) {
        MainScope().launch {
            FolderService.INSTANCE.get(context).createFolderWithItems(title, componentKeys)
        }
    }
}
