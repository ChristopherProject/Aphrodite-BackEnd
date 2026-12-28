package it.adrian.aphrodite

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView

/** Only grant the capture devices explicitly selected for the configured VPS. */
internal class BrowserChrome(
    private val app: Activity,
    private val browser: WebView,
    private val trusted: (Uri) -> Boolean
) : WebChromeClient() {
    companion object { const val MEDIA = 71; const val FILE = 72 }
    private var capture: PermissionRequest? = null
    private var picker: ValueCallback<Array<Uri>>? = null
    private val devices = mapOf(
        PermissionRequest.RESOURCE_VIDEO_CAPTURE to Manifest.permission.CAMERA,
        PermissionRequest.RESOURCE_AUDIO_CAPTURE to Manifest.permission.RECORD_AUDIO
    )

    override fun onPermissionRequest(request: PermissionRequest) {
        if (!trusted(request.origin) || capture != null || request.resources.isEmpty() ||
            request.resources.any { it !in devices }) return request.deny()
        capture = request
        val names = request.resources.joinToString(" e ") {
            if (it == PermissionRequest.RESOURCE_VIDEO_CAPTURE) "fotocamera" else "microfono"
        }
        AlertDialog.Builder(app).setMessage("Consenti ad Aphrodite di usare $names?")
            .setOnCancelListener { reject(request) }
            .setNegativeButton("No") { _, _ -> reject(request) }
            .setPositiveButton("Consenti") { _, _ ->
                if (capture === request) {
                    val missing = request.resources.mapNotNull { devices[it] }
                        .filter { app.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
                    if (missing.isEmpty()) finishPermission()
                    else app.requestPermissions(missing.toTypedArray(), MEDIA)
                }
            }.show()
    }

    private fun reject(request: PermissionRequest) {
        if (capture === request) {
            capture = null
            request.deny()
        }
    }

    fun finishPermission() {
        val request = capture ?: return
        capture = null
        if (browser.url?.let { trusted(Uri.parse(it)) } == true && trusted(request.origin) &&
            request.resources.all { app.checkSelfPermission(devices.getValue(it)) == PackageManager.PERMISSION_GRANTED })
            request.grant(request.resources)
        else request.deny()
    }

    override fun onPermissionRequestCanceled(request: PermissionRequest) {
        if (request === capture) capture = null
    }

    override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>,
                                   options: FileChooserParams): Boolean {
        if (picker != null || view.url?.let { trusted(Uri.parse(it)) } != true) return false
        picker = callback
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            val types = options.acceptTypes.filter { it.contains('/') }
            if (types.isNotEmpty()) putExtra(Intent.EXTRA_MIME_TYPES, types.toTypedArray())
        }
        try {
            app.startActivityForResult(intent, FILE)
        } catch (_: android.content.ActivityNotFoundException) {
            finishFile(Activity.RESULT_CANCELED, null)
        }
        return true
    }

    fun finishFile(result: Int, data: Intent?) {
        val callback = picker ?: return
        picker = null
        val uri = data?.data?.takeIf { it.scheme == "content" && result == Activity.RESULT_OK }
        callback.onReceiveValue(uri?.let { arrayOf(it) })
    }

    fun clear() {
        capture?.let { reject(it) }
        finishFile(Activity.RESULT_CANCELED, null)
    }
}
