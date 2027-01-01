package com.danyt.meerkat.app

import com.danyt.meerkat.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionsTest {
    @Test
    fun `the version that is built says what it has brought`() {
        val latest = Versions.first()
        assertEquals(BuildConfig.VERSION_CODE, latest.code)
        assertEquals(BuildConfig.VERSION_NAME.substringBefore('-'), latest.name)
    }

    @Test
    fun `all versions are there, back to the first one`() {
        assertEquals((BuildConfig.VERSION_CODE downTo 1).toList(), Versions.map { it.code })
        assertTrue(Versions.all { it.news.isNotEmpty() })
    }

    @Test
    fun `the news lead to places that there are`() {
        val places = Features.map { it.route } + Routes.FEATURES + SearchPlaces.map { it.route }
        val routes = Versions.flatMap { it.news }.mapNotNull { it.route }
        assertEquals(emptyList<String>(), routes - places.toSet())
    }
}
