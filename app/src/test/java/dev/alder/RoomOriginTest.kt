package dev.alder

import org.junit.Assert.*
import org.junit.Test

class RoomOriginTest {
    private val production = "https://chadflix-watch.chadflix-watch.workers.dev"
    private val staging = "https://chadflix-watch-staging.chadflix-watch.workers.dev"

    @Test fun releaseRcAndTestCopiesJoinProduction() {
        for (version in listOf("1.4-chadflix.28", "1.4-chadflix.28-rc1", "1.4-chadflix.28-rc1ab", "1.4-chadflix.28-rc1ab100", "1.4-chadflix.28-exp15")) {
            assertEquals(version, production, RoomAdapter.origin(version))
            assertFalse(version, RoomAdapter.staging(version)) // no adb fault switch
        }
    }

    @Test fun wtStagingBuildsKeepStagingAndTheFaultSwitch() {
        for (version in listOf("1.4-chadflix.28-wt-staging", "1.4-chadflix.28-wt-staging14")) {
            assertEquals(version, staging, RoomAdapter.origin(version))
            assertTrue(version, RoomAdapter.staging(version))
        }
    }

    @Test fun demoBuildsInstallNothing() {
        for (version in listOf("1.4-chadflix.28-demo", "1.4-chadflix.28-demo-nc50", "1.4-chadflix.28-demo-wt-staging")) {
            assertNull(version, RoomAdapter.origin(version))
            assertFalse(version, RoomAdapter.staging(version))
        }
    }
}
