package com.rootscope.toolkit.core

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Report — assembles a Markdown report from captured sections and writes it
 * to the app's export dir. Also builds the JSON evidence bundle used by
 * the UI's "Export report" action.
 */
object Report {

    data class Section(
        val title: String,
        val bodyMarkdown: String,
        val tablesJson: String? = null,
    )

    fun timestamp(): String =
        SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())

    fun renderMarkdown(title: String, scope: String, sections: List<Section>): String {
        val sb = StringBuilder()
        sb.appendLine("# $title")
        sb.appendLine()
        sb.appendLine("- Generated: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}")
        sb.appendLine("- Engagement scope: $scope")
        sb.appendLine()
        for (s in sections) {
            sb.appendLine("## ${s.title}")
            sb.appendLine()
            sb.appendLine(s.bodyMarkdown.trimEnd())
            sb.appendLine()
        }
        return sb.toString()
    }

    fun write(dir: File, title: String, scope: String, sections: List<Section>): File {
        val name = "rootscope-${timestamp()}.md"
        val f = File(dir.apply { mkdirs() }, name)
        f.writeText(renderMarkdown(title, scope, sections))
        return f
    }
}
