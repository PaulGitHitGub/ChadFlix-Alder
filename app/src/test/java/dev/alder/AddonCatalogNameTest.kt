package dev.alder

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** A row's name when the add-on's catalog has none. */
class AddonCatalogNameTest {
    private fun catalogs(manifest: String) = Addon(JSONObject("""{"manifest":$manifest}""")).catalogs

    @Test fun aNamelessCatalogTakesTheAddonsName() {
        // Public Domain Movies' manifest: its one catalog has no name, and its id is a single long word.
        val c = catalogs("""{"id":"org.stremio.pubdomainmovies","name":"Public Domain Movies",
            "catalogs":[{"type":"movie","id":"publicdomainmovies","extra":[{"name":"skip"},{"name":"search"}]}]}""").single()
        assertEquals("Public Domain Movies", c.name)
    }

    @Test fun ownNameFirstThenTheId() {
        assertEquals("Top", catalogs("""{"name":"Addon","catalogs":[{"type":"movie","id":"top","name":"Top"}]}""").single().name)
        assertEquals("top", catalogs("""{"name":" ","catalogs":[{"type":"movie","id":"top","name":""}]}""").single().name)
    }
}
