package com.kinetix3d.render.export

import com.kinetix3d.media.ProxyDecisionPolicy

object ExportSourceGuard {
    fun validate(
        sourcePath: String,
        overlayPath: String?,
    ) {
        ProxyDecisionPolicy.assertNotProxyPath(sourcePath, "source")
        overlayPath?.let { ProxyDecisionPolicy.assertNotProxyPath(it, "overlay") }
    }
}
