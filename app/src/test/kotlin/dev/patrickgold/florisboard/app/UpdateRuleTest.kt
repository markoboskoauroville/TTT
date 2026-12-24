/*
 * Copyright (C) 2026 Marko Bosko, Mantra Productions
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** TU1 (24.12.2026): when TTT looks for a new build, which release is newer, and when it may install. */
class UpdateRuleTest {
    private val min = 60_000L

    @Test fun `the first run always looks`() = assertTrue(UpdateRule.due(last = null, now = 5))

    @Test fun `within ten minutes it does not look again`() {
        assertFalse(UpdateRule.due(last = 100 * min, now = 100 * min))
        assertFalse(UpdateRule.due(last = 100 * min, now = 110 * min - 1))
    }

    @Test fun `after ten minutes it looks again`() = assertTrue(UpdateRule.due(last = 100 * min, now = 110 * min))

    @Test fun `a newer release is taken`() = assertEquals(1746L, UpdateRule.newer("build-746", 1745))

    @Test fun `the same and an older release are not`() {
        assertNull(UpdateRule.newer("build-745", 1745))
        assertNull(UpdateRule.newer("build-744", 1745))
    }

    @Test fun `a tag that is not a build is not a version`() {
        assertNull(UpdateRule.newer("", 1745))
        assertNull(UpdateRule.newer("latest", 1745))
        assertNull(UpdateRule.newer("v9.9.9", 1745))
    }

    @Test fun `typing or a take in progress holds the install back`() {
        assertFalse(UpdateRule.quiet(lastTouch = 1000, now = 1000 + 29_999, working = false))
        assertTrue(UpdateRule.quiet(lastTouch = 1000, now = 1000 + 30_000, working = false))
        assertFalse(UpdateRule.quiet(lastTouch = 1000, now = 1000 + 30 * min, working = true))
    }

    @Test fun `a build he did not let in is not pushed at him again at once`() {
        assertTrue(UpdateRule.mayTry(1746, triedBuild = 0, triedAt = 0, now = 50 * min))
        assertFalse(UpdateRule.mayTry(1746, triedBuild = 1746, triedAt = 50 * min, now = 60 * min))
        assertTrue(UpdateRule.mayTry(1746, triedBuild = 1746, triedAt = 50 * min, now = 50 * min + 180 * min))
        assertTrue(UpdateRule.mayTry(1747, triedBuild = 1746, triedAt = 50 * min, now = 51 * min))
    }
}
