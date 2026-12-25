/*
 * Copyright (C) 2026 BitChord Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 */
package com.music.bitchord.data.themes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The store is touched by a screen that must never crash, so every entry point
 * has to answer safely before — or without — an Application context. These run
 * without one on purpose.
 */
class MobileThemeStoreSafetyTest {

    @Test
    fun `every call is safe before init`() {
        MobileThemeStore.restore()
        assertEquals(emptyList<Any>(), MobileThemeStore.catalog.value)
        assertNull(MobileThemeStore.active.value)
        assertNull(MobileThemeStore.lastError.value)
        assertFalse(MobileThemeStore.isCached("clay"))
        assertFalse(MobileThemeStore.isCached(MobileThemeStore.BUILT_IN_ID))
    }

    @Test
    fun `a catalog cached before init is ignored, not fatal`() {
        MobileThemeStore.cacheCatalog("""{"platform":"mobile","themes":[]}""")

        assertEquals(emptyList<Any>(), MobileThemeStore.catalog.value)
    }

    @Test
    fun `the network check never throws before the settings exist`() {
        MobileThemeStore.networkAllowed()
    }

    @Test
    fun `a broken catalog leaves the list empty and records nothing`() {
        MobileThemeStore.cacheCatalog("not json")

        assertEquals(emptyList<Any>(), MobileThemeStore.catalog.value)
        assertNull(MobileThemeStore.lastError.value)
    }
}
