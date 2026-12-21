package io.github.meokey.librebridge

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Mechanical contrast gate (v0.4.7, Bill 2026-12-21): the same
 * invisible-text bug shipped three times (v0.3.0 white-on-white
 * inputs, v0.3.1 dialog translucency, v0.4.6 owner-name dialog
 * fields same-colour-as-background). Root cause every time: a
 * view's text/hint/background colours were inherited from a theme
 * instead of specified. This test scans sources and fails CI if
 * any EditText lacks explicit textColor + hintColor + background:
 * layout EditTexts must use @style/Input (which pins all three)
 * or declare all three attributes; programmatic EditText(...)
 * constructions must call setTextColor, setHintTextColor and
 * setBackground* in the same file. No inheritance, no exceptions.
 *
 * shortcut: programmatic check is file-level, not per-construction
 * (a file with two EditTexts where only one sets colours passes);
 * upgrade to per-construction parsing if a second programmatic
 * EditText ever appears. Layout check is exact per element.
 */
class UiContrastGateTest {

    private fun mainDir(): File {
        // Unit tests run with the module dir as working directory;
        // tolerate repo-root invocation too.
        for (candidate in listOf("src/main", "app/src/main")) {
            val dir = File(candidate)
            if (dir.isDirectory) return dir
        }
        fail("src/main not found from ${File(".").absolutePath}")
        error("unreachable")
    }

    @Test
    fun `every layout EditText pins text hint and background colours`() {
        val layouts = File(mainDir(), "res/layout").listFiles()
            ?.filter { it.extension == "xml" } ?: emptyList()
        assertTrue("no layouts scanned", layouts.isNotEmpty())
        val problems = mutableListOf<String>()
        for (layout in layouts) {
            val text = layout.readText()
            // Each <EditText ... /> block.
            for (match in Regex("<EditText\\b[^>]*?/>", RegexOption.DOT_MATCHES_ALL)
                .findAll(text)) {
                val block = match.value
                val usesInputStyle = block.contains("@style/Input")
                val explicit = listOf(
                    "android:textColor=", "android:textColorHint=",
                    "android:background=",
                ).all { block.contains(it) }
                if (!usesInputStyle && !explicit) {
                    problems += "${layout.name}: EditText without " +
                        "@style/Input or explicit textColor/textColorHint/background: " +
                        block.take(160).replace("\n", " ")
                }
            }
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    @Test
    fun `Input style pins all three colours`() {
        val styles = File(mainDir(), "res/values/styles.xml").readText()
        val input = Regex(
            "<style name=\"Input\">(.*?)</style>", RegexOption.DOT_MATCHES_ALL,
        ).find(styles)?.groupValues?.get(1)
        assertTrue("Input style missing", input != null)
        for (attr in listOf(
            "android:textColor", "android:textColorHint", "android:background",
        )) {
            assertTrue("Input style lacks $attr", input!!.contains(attr))
        }
    }

    @Test
    fun `programmatic EditText sets text hint and background colours`() {
        val sources = File(mainDir(), "java").walkTopDown()
            .filter { it.extension == "kt" }.toList()
        assertTrue("no kotlin sources scanned", sources.isNotEmpty())
        val problems = mutableListOf<String>()
        for (source in sources) {
            val text = source.readText()
            if (!text.contains("EditText(")) continue
            for (call in listOf(
                "setTextColor(", "setHintTextColor(", "setBackground",
            )) {
                if (!text.contains(call)) {
                    problems += "${source.name}: constructs EditText " +
                        "but never calls $call"
                }
            }
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }
}
