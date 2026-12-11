package com.cuber.bookvoice

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File
import androidx.core.content.edit
import androidx.core.net.toUri

/** Дополнительные папки полки. Старые пути сохраняются до повторного выбора,
 *  новые записи содержат SAF-адрес с сохранённым разрешением. Удаление папки
 *  из сканирования оставляет доступ к уже добавленным книгам. */
object ScanFolders {

    const val KEY = "scan_folders"

    private fun prefs(c: Context) = c.getSharedPreferences("reader", Context.MODE_PRIVATE)

    /** Отсортированные по имени папки: так список стабилен между показами. */
    fun list(c: Context): List<String> {
        val raw = prefs(c).getStringSet(KEY, null) ?: return emptyList()
        return raw.sortedWith(compareBy({ name(it).lowercase() }, { it.lowercase() }))
    }

    fun tree(value: String): Uri? = value.toUri().takeIf {
        it.scheme == "content" && DocumentsContract.isTreeUri(it)
    }

    fun documentKey(uri: Uri): Pair<String, String>? {
        if (uri.scheme != "content") return null
        val authority = uri.authority ?: return null
        val id = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull() ?: return null
        return authority to id
    }

    fun name(value: String): String {
        val uri = tree(value) ?: return File(value).name.ifBlank { value }
        return runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
            ?.substringAfter(':')?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: uri.authority.orEmpty()
    }

    fun needsSelection(c: Context, value: String): Boolean {
        val tree = tree(value) ?: return !AllFiles.granted(c)
        return !AllFiles.hasFolderAccess(c, tree)
    }

    @Synchronized
    fun add(c: Context, tree: Uri): Boolean =
        replaceLegacyPaths(c, listOf(tree), addNew = true)

    @Synchronized
    fun reuseFolderGrants(c: Context) {
        if (list(c).none { tree(it) == null }) return
        val grants = c.contentResolver.persistedUriPermissions.filter { it.isReadPermission }.map { it.uri }
        replaceLegacyPaths(c, grants.filter { tree(it.toString()) != null }, addNew = false)
    }

    private fun replaceLegacyPaths(c: Context, grants: List<Uri>, addNew: Boolean): Boolean {
        val p = prefs(c)
        val previous = p.getStringSet(KEY, null).orEmpty()
        val updated = previous.toMutableSet()
        for (grant in grants) {
            if (grant.authority == "com.android.externalstorage.documents") {
                val path = AllFiles.resolveDir(c, grant)?.path
                if (path != null && updated.removeAll {
                        tree(it) == null && runCatching { File(it).canonicalPath }.getOrNull() == path
                    }
                ) updated.add(grant.toString())
            }
            if (addNew) updated.add(grant.toString())
        }
        if (updated == previous) return false
        p.edit { putStringSet(KEY, updated) }
        return true
    }

    @Synchronized
    fun remove(c: Context, path: String): Boolean {
        val p = prefs(c)
        val set = (p.getStringSet(KEY, null) ?: emptySet()).toMutableSet()
        if (!set.remove(path)) return false
        p.edit { putStringSet(KEY, set) }
        Diag.log(c, "shelf", "папка для сканирования убрана: $path")
        return true
    }
}
