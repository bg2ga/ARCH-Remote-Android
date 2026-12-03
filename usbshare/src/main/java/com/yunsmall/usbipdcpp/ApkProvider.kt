package com.yunsmall.usbipdcpp

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileNotFoundException

/** 把在线升级下载的 APK 临时暴露给系统安装器。 */
class ApkProvider : ContentProvider() {
    companion object {
        const val AUTHORITY = BuildConfig.APPLICATION_ID + ".files"
    }

    override fun onCreate(): Boolean = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val dir = File(requireNotNull(context).cacheDir, "upgrade")
        val name = uri.lastPathSegment ?: throw FileNotFoundException("缺少文件名")
        val file = File(dir, name)
        val base = dir.canonicalPath + File.separator
        if (!file.canonicalPath.startsWith(base)) throw FileNotFoundException("非法路径")
        if (!file.exists()) throw FileNotFoundException(name)
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String = "application/vnd.android.package-archive"
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
