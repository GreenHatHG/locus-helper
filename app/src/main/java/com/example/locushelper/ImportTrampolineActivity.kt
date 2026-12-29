package com.example.locushelper

import android.app.Activity
import android.os.Bundle
import android.widget.Toast
import androidx.core.content.FileProvider
import locus.api.android.ActionFiles
import locus.api.android.utils.LocusUtils
import java.io.File

class ImportTrampolineActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val locus = LocusUtils.getActiveVersion(this)
        val gpxPath = intent.getStringExtra(LocusAutomationService.EXTRA_GPX_PATH)
        val file = gpxPath?.let(::File)
        when {
            locus == null -> toast("未找到 Locus Map")
            file == null || !file.isFile -> toast("未找到 GPX 文件")
            else -> {
                val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
                if (!ActionFiles.importFileLocus(this, uri, "application/gpx+xml", locus, true)) {
                    toast("Locus 无法接收该 GPX 文件")
                }
            }
        }
        finish()
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }
}
