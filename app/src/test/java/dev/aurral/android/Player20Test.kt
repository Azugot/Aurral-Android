package dev.aurral.android

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class Player20Test {
    private fun upcoming(order:List<Int>,current:Int,repeat:Boolean,limit:Int)=upcoming(current,limit) { index ->
        order.getOrNull(order.indexOf(index)+1) ?: if(repeat) order.first() else -1
    }
    @Test fun preloadsFollowShuffleAndWrapOnlyWithRepeat() {
        val order=listOf(5,1,3,2)
        assertEquals(listOf(3,2),upcoming(order,1,false,2))
        assertEquals(listOf(2),upcoming(order,3,false,2))
        assertEquals(listOf(2,5),upcoming(order,3,true,2))
        assertEquals(listOf(5,1,3),upcoming(order,2,true,8))
    }

    @Test fun preloadBoundsAndMissingIndex() {
        val order=(0..20).toList()
        assertEquals(8,upcoming(order,0,false,100).size)
        assertTrue(upcoming(order,1,true,0).isEmpty())
        assertTrue(upcoming(order,-1,true,8).isEmpty())
        assertTrue(upcoming(listOf(0),0,true,8).isEmpty())
    }

    @Test fun jamClockHandlesPauseSkewAndTrackBoundary() {
        assertEquals(1300L,jamPosition(1000,true,200,500,2000))
        assertEquals(1000L,jamPosition(1000,false,200,500,2000))
        assertEquals(1000L,jamPosition(1000,true,500,200,2000))
        assertEquals(2000L,jamPosition(1000,true,100,5000,2000))
    }

    @Test fun playlistIdentityUsesLibraryIdBeforeText() {
        val song=Track(10,20,"Song","Artist","Album")
        fun row(job:String,id:Int,album:String)=JSONObject().put("id",job).put("libraryTrackId",id)
            .put("trackName","Song").put("artistName","Artist").put("albumName",album)
        val rows=listOf(row("a",10,"Other"),row("b",11,"Album"),row("c",0,"Album"),row("d",0,"Live"))
        assertEquals(listOf("a","c"),matchingJobs(rows,song))
    }
}
