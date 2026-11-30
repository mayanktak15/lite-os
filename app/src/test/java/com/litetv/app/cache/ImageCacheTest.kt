package com.litetv.app.cache

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageCacheTest {

    private class FakeView(var tag: String? = null, var imageUrl: String? = null)

    @Test
    fun `single fetch notifies all waiting views for duplicate url`() {
        val coordinator = ImageLoadCoordinator<FakeView>()
        val url = "https://example.com/logo.png"
        val view1 = FakeView(tag = url)
        val view2 = FakeView(tag = url)
        val view3 = FakeView(tag = url)

        assertTrue(coordinator.enqueue(url, view1))
        assertFalse(coordinator.enqueue(url, view2))
        assertFalse(coordinator.enqueue(url, view3))

        val waiters = coordinator.complete(url)
        assertEquals(listOf(view1, view2, view3), waiters)

        waiters.filter { it.tag == url }.forEach { it.imageUrl = url }
        assertEquals(url, view1.imageUrl)
        assertEquals(url, view2.imageUrl)
        assertEquals(url, view3.imageUrl)
    }

    @Test
    fun `recycled view with changed tag does not receive stale image`() {
        val coordinator = ImageLoadCoordinator<FakeView>()
        val oldUrl = "https://example.com/old.png"
        val newUrl = "https://example.com/new.png"
        val view = FakeView(tag = oldUrl)

        assertTrue(coordinator.enqueue(oldUrl, view))
        // Simulate RecyclerView recycling the view for another channel
        view.tag = newUrl

        val waiters = coordinator.complete(oldUrl)
        waiters.filter { it.tag == oldUrl }.forEach { it.imageUrl = oldUrl }

        assertEquals(null, view.imageUrl)
    }

    @Test
    fun `failed request removes url so subsequent request can retry`() {
        val coordinator = ImageLoadCoordinator<FakeView>()
        val url = "https://example.com/flaky.png"
        val view1 = FakeView(tag = url)
        val view2 = FakeView(tag = url)

        assertTrue(coordinator.enqueue(url, view1))
        coordinator.fail(url)

        // Next request should be treated as a fresh fetch
        assertTrue(coordinator.enqueue(url, view2))
        assertEquals(listOf(view2), coordinator.complete(url))
    }
}
