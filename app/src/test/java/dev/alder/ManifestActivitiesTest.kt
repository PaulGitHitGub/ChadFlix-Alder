package dev.alder

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every screen the app can open is in the manifest: one that isn't crashes the app the moment something opens it. */
class ManifestActivitiesTest {
    private val main = File("src/main").takeIf { it.exists() } ?: File("app/src/main")

    @Test fun everyScreenIsDeclared() {
        val screens = Regex("""^(?:internal\s+)?class\s+(\w+)\b[^:{]*:\s*(?:Screen|ExploreScreen|Activity)\(""", RegexOption.MULTILINE)
        val found = File(main, "java/dev/alder").walk().filter { it.extension == "kt" }
            .flatMap { file -> screens.findAll(file.readText()).map { it.groupValues[1] } }.toSet()
        val manifest = File(main, "AndroidManifest.xml").readText()
        val declared = Regex("""<activity\b[^>]*android:name="\.(\w+)"""").findAll(manifest).map { it.groupValues[1] }.toSet()
        assertTrue("found no screens: the pattern is stale", found.containsAll(listOf("MainActivity", "SearchActivity", "MovieFinishedActivity")))
        assertTrue("Not in AndroidManifest.xml: ${found - declared}", (found - declared).isEmpty())
    }
}
