package com.david.radio

import android.content.ComponentName
import androidx.media3.session.MediaBrowser
import androidx.media3.session.SessionToken
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.TimeUnit

/** What Android Auto sees: the browse tree, search and playing from it, through the same service. */
@RunWith(AndroidJUnit4::class)
class BrowseTreeTest {
    @Test fun tree() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val ins = InstrumentationRegistry.getInstrumentation()
        lateinit var b: MediaBrowser
        ins.runOnMainSync { }
        val f = MediaBrowser.Builder(ctx, SessionToken(ctx, ComponentName(ctx, com.david.radio.play.RadioService::class.java))).setApplicationLooper(android.os.Looper.getMainLooper()).buildAsync()
        b = f.get(10, TimeUnit.SECONDS)
        fun <T> m(x: () -> com.google.common.util.concurrent.ListenableFuture<T>): T { var r: com.google.common.util.concurrent.ListenableFuture<T>? = null; ins.runOnMainSync { r = x() }; return r!!.get(30, TimeUnit.SECONDS) }
        val root = m { b.getLibraryRoot(null) }.value!!
        val top = m { b.getChildren(root.mediaId, 0, 50, null) }.value!!
        println("TREE root: " + top.map { it.mediaMetadata.title })
        for (id in listOf("pinned", "recent", "top", "genres", "countries")) {
            val c = m { b.getChildren(id, 0, 100, null) }.value ?: emptyList()
            println("TREE $id: ${c.size} " + c.take(4).map { it.mediaMetadata.title })
            if (id !in listOf("recent", "pinned")) assertTrue("$id is empty", c.isNotEmpty())
        }
        val jazz = m { b.getChildren("tag:jazz", 0, 20, null) }.value!!
        println("TREE tag:jazz: " + jazz.take(3).map { it.mediaMetadata.title })
        m { b.search("rock", null) }
        val found = m { b.getSearchResult("rock", 0, 10, null) }.value!!
        println("TREE search rock: " + found.take(3).map { it.mediaMetadata.title })
        assertTrue(found.isNotEmpty())
        // play from the jazz list by id only, as the car does
        ins.runOnMainSync { b.setMediaItem(androidx.media3.common.MediaItem.Builder().setMediaId(jazz[1].mediaId).build()); b.prepare(); b.play() }
        Thread.sleep(9000)
        var state = ""
        ins.runOnMainSync { state = "playing=${b.isPlaying} item=${b.currentMediaItem?.mediaMetadata?.station} queue=${b.mediaItemCount} index=${b.currentMediaItemIndex}" }
        println("TREE play: $state")
        assertTrue(state.contains("playing=true"))
        ins.runOnMainSync { b.seekToNextMediaItem() }
        Thread.sleep(6000)
        ins.runOnMainSync { state = "playing=${b.isPlaying} item=${b.currentMediaItem?.mediaMetadata?.station} index=${b.currentMediaItemIndex}" }
        println("TREE next: $state")
        ins.runOnMainSync { b.stop(); b.release() }
    }
}
