package com.cuber.bookvoice

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File

/** Доступ по прямому пути для Android 7–9 и сопоставление SAF-адресов со старыми путями. */
object AllFiles {

    val supportsLegacyAccess: Boolean get() = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q

    fun granted(context: Context): Boolean = supportsLegacyAccess && legacyGranted(context)

    /** Разрешения на хранилище до Android 10 (API 24–28). */
    private fun legacyGranted(c: Context): Boolean =
        c.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED &&
            c.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED

    private val legacyPerms = arrayOf(
        android.Manifest.permission.READ_EXTERNAL_STORAGE,
        android.Manifest.permission.WRITE_EXTERNAL_STORAGE,
    )

    private const val REQ_LEGACY_STORAGE = 4211

    /** Дополнительный доступ для старых записей на Android 7–9. */
    fun openSettings(context: Context) {
        if (!supportsLegacyAccess) return
        val activity = context as? android.app.Activity ?: return
        activity.requestPermissions(legacyPerms, REQ_LEGACY_STORAGE)
    }

    /** Сохранить только те права, которые провайдер действительно выдал. */
    fun persistFolder(context: Context, tree: Uri, write: Boolean): Boolean {
        if (!DocumentsContract.isTreeUri(tree)) return false
        val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
        val flags = if (write) read or Intent.FLAG_GRANT_WRITE_URI_PERMISSION else read
        return runCatching { context.contentResolver.takePersistableUriPermission(tree, flags) }.isSuccess
    }

    fun hasFolderAccess(context: Context, tree: Uri, write: Boolean = false): Boolean =
        context.contentResolver.persistedUriPermissions.any {
            it.uri == tree && it.isReadPermission && (!write || it.isWritePermission)
        }

    /** Сопоставить SAF-tree с реальным каталогом на диске. Tree внешнего
     *  хранилища имеет вид content://…/tree/<том>:<путь>; том «primary» — это
     *  /storage/emulated/0, остальные тома Android монтирует в /storage/<том>
     *  (так выглядит и карта MixPlorer: 0A99-3BD7:Books → /storage/0A99-3BD7/Books).
     *  Не можем сопоставить (чужой sandbox-провайдер) → null, остаёмся на SAF. */
    fun resolveDir(context: Context, tree: Uri): File? {
        return try {
            val doc = DocumentsContract.getTreeDocumentId(tree)
            val colon = doc.indexOf(':')
            if (colon <= 0) return null
            val volume = doc.substring(0, colon)
            val rel = doc.substring(colon + 1)
            val root = when {
                volume == "primary" -> primaryStorageDirectory(context) ?: return null
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
                    context.getSystemService(StorageManager::class.java)?.storageVolumes
                        ?.firstOrNull { it.uuid.equals(volume, ignoreCase = true) }?.directory ?: return null
                else -> File("/storage", volume.takeIf { it.matches(Regex("[A-Za-z0-9-]+")) } ?: return null)
            }
            if (!root.isDirectory) return null
            val canonicalRoot = root.canonicalFile
            val candidate = File(canonicalRoot, rel).canonicalFile
            candidate.takeIf { it == canonicalRoot || it.path.startsWith(canonicalRoot.path + File.separator) }
        } catch (_: Exception) {
            null
        }
    }

    internal fun primaryStorageDirectory(context: Context): File? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            context.getSystemService(StorageManager::class.java)?.primaryStorageVolume?.directory
        } else {
            // StorageVolume.directory доступен начиная с Android 11.
            Environment.getExternalStorageDirectory()
        }

    /** Записать файл реальным путём в папку выбранного дерева. Вернёт File или
     *  null (нет доступа / не сопоставилось / запись не удалась). */
    fun writeViaRealPath(context: Context, tree: Uri, name: String, bytes: ByteArray): File? {
        if (!granted(context)) return null
        val dir = resolveDir(context, tree) ?: return null
        return try {
            if (!dir.isDirectory) dir.mkdirs()
            val f = File(dir, name)
            f.writeBytes(bytes)
            f
        } catch (_: Exception) {
            null
        }
    }

    /** Проверка реальным путём: можем ли создать и удалить файл в папке дерева. */
    fun probeViaRealPath(context: Context, tree: Uri): Boolean {
        if (!granted(context)) return false
        val dir = resolveDir(context, tree) ?: return false
        return try {
            if (!dir.isDirectory) dir.mkdirs()
            val f = File.createTempFile("BookVoice_probe_", ".tmp", dir)
            try {
                f.writeBytes(byteArrayOf(1))
                true
            } finally {
                f.delete()
            }
        } catch (_: Exception) {
            false
        }
    }

    /** Спросить владельца: включить «Доступ ко всем файлам» — выбранная папка
     *  не даёт писать обычным SAF-способом, но заработает реальным путём. */
    fun ask(activity: android.app.Activity, explain: String) {
        if (!supportsLegacyAccess || granted(activity)) return
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.all_files_title)
            .setMessage(explain)
            .setPositiveButton(R.string.all_files_open) { _, _ -> openSettings(activity) }
            .setNegativeButton(R.string.all_files_later, null)
            .show()
    }
}
