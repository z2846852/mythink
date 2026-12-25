package com.z2846852.mysoul

import org.junit.Assert.*
import org.junit.Test

class AlbumBrowsePolicyTest {
    @Test fun firstAndOldCalendarOnlyVisitsStartAtPhotosButExplicitDateSurvives() {
        assertTrue(AlbumBrowsePolicy.initialScope(null,null,null).all)
        assertEquals("2026-12-01", AlbumBrowsePolicy.initialScope("2026-12-01",null,null).day)
        assertEquals("2026-12-01/2026-12-15", AlbumBrowsePolicy.initialScope(null,"2026-12-01","2026-12-15").key())
        assertTrue(AlbumBrowsePolicy.initialScope(null,"2026-12-15","2026-12-01").all)
    }
    private fun action(allowed:Boolean=true,full:Boolean=true,loading:Boolean=false,error:String="",
                       empty:Boolean=false,scoped:Boolean=true,resultEmpty:Boolean=false,filter:Boolean=false) =
        AlbumBrowsePolicy.notice(allowed,full,loading,error,empty,scoped,resultEmpty,filter).action
    @Test fun noPermissionIsNotAnEmptyLibraryAndNeverSilentlyRequestsAccess() {
        assertEquals(AlbumBrowsePolicy.Action.PERMISSION,action(allowed=false,empty=true))
        assertEquals(AlbumBrowsePolicy.Action.PERMISSION,action(full=false,empty=true))
        assertEquals(AlbumBrowsePolicy.Action.RETRY,action(empty=true))
        assertEquals(AlbumBrowsePolicy.Action.PERMISSION,action(full=false))
    }
    @Test fun errorLoadingEmptyResultsAndVisiblePhotosAreDistinct() {
        assertEquals(AlbumBrowsePolicy.Action.RETRY,action(error="error",empty=true))
        assertEquals(AlbumBrowsePolicy.Action.NONE,action(loading=true,empty=true))
        assertEquals(AlbumBrowsePolicy.Action.ALL,action(resultEmpty=true,filter=true))
        assertEquals(AlbumBrowsePolicy.Action.ALL,action(resultEmpty=true))
        assertEquals(AlbumBrowsePolicy.Action.NONE,action())
    }
}
