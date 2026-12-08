package com.z2846852.mysoul

import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test

class GalleryMealIndexTest {
    private val day = LocalDate.parse("2026-12-08")
    private val a = "a".repeat(32)
    private val b = "b".repeat(32)

    @Test fun newUploadGoesRedThenConfirmationGoesGreenAndNewPhotoInvalidatesIt() {
        val index = GalleryMealIndex.newMonth()
        val days = GalleryMealIndex.days(index)
        assertNull(GalleryMealIndex.status(days.optJSONObject(day.toString())))
        assertTrue(GalleryMealIndex.append(index,day,a,"lunch",""))
        val row = days.getJSONObject(day.toString())
        val photos = row.getJSONArray("p")
        val rev = GalleryMealIndex.revision(photos)
        assertEquals(GalleryMealIndex.PENDING,GalleryMealIndex.status(row))
        row.put("r",rev)
        assertEquals(GalleryMealIndex.CONFIRMED,GalleryMealIndex.status(row))
        assertFalse(GalleryMealIndex.append(index,day,a,"lunch",""))
        assertEquals(GalleryMealIndex.CONFIRMED,GalleryMealIndex.status(row))
        assertTrue(GalleryMealIndex.append(index,day,b,"dinner",""))
        assertEquals(rev,row.getString("prev"))
        assertEquals(GalleryMealIndex.PENDING,GalleryMealIndex.status(row))
        row.put("r",rev)
        assertEquals(GalleryMealIndex.PENDING,GalleryMealIndex.status(row))
    }
    @Test fun deterministicIndexAndPhotoPathsDoNotContainPersonalNote() {
        assertEquals("nutrition/v1/index/2026-12.json",GalleryMealIndex.monthPath(YearMonth.from(day)))
        assertEquals("nutrition/v1/photos/2026-12-08/$a.jpg",GalleryMealIndex.imagePath(day,a))
        assertEquals("nutrition/v1/final/2026-12-08/$a.json",GalleryMealIndex.resultPath(day,a))
    }
}
