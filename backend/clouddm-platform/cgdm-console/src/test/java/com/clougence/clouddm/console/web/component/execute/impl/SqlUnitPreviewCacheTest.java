package com.clougence.clouddm.console.web.component.execute.impl;

import static org.junit.Assert.*;

import org.junit.Test;

import com.clougence.clouddm.console.web.component.execute.unit.SqlExecutionViewVO;
import com.clougence.clouddm.console.web.component.execute.unit.SqlUnitPreviewCache;

public class SqlUnitPreviewCacheTest {

    @Test
    public void expiredEntryIsNotReturned() {
        SqlUnitPreviewCache cache = new SqlUnitPreviewCache();
        SqlExecutionViewVO view = new SqlExecutionViewVO();
        cache.put("12:hash", view, 10, 1_000L);

        assertSame(view, cache.get("12:hash", 1_000L + SqlUnitPreviewCache.TTL_MS - 1));
        assertNull(cache.get("12:hash", 1_000L + SqlUnitPreviewCache.TTL_MS));
    }

    @Test
    public void entryCapEvictsLeastRecentlyUsed() {
        SqlUnitPreviewCache cache = new SqlUnitPreviewCache();
        for (int i = 0; i < SqlUnitPreviewCache.MAX_ENTRIES; i++) {
            cache.put("k" + i, new SqlExecutionViewVO(), 0, 100L);
        }
        // touch k0 so k1 is the least recently used
        assertNotNull(cache.get("k0", 100L));
        cache.put("overflow", new SqlExecutionViewVO(), 0, 100L);

        assertEquals(SqlUnitPreviewCache.MAX_ENTRIES, cache.size());
        assertNotNull(cache.get("k0", 100L));
        assertNull(cache.get("k1", 100L));
        assertNotNull(cache.get("overflow", 100L));
    }

    @Test
    public void totalCharCapEvictsOldestUntilWithinBudget() {
        SqlUnitPreviewCache cache = new SqlUnitPreviewCache();
        int chunk = (int) (SqlUnitPreviewCache.MAX_TOTAL_CHARS / 2);
        cache.put("a", new SqlExecutionViewVO(), chunk, 100L);
        cache.put("b", new SqlExecutionViewVO(), chunk, 100L);
        cache.put("c", new SqlExecutionViewVO(), chunk, 100L);

        assertNull(cache.get("a", 100L));
        assertNotNull(cache.get("b", 100L));
        assertNotNull(cache.get("c", 100L));
        assertEquals(2, cache.size());
    }

    @Test
    public void clearDropsEverything() {
        SqlUnitPreviewCache cache = new SqlUnitPreviewCache();
        cache.put("k", new SqlExecutionViewVO(), 10, 100L);
        cache.clear();

        assertEquals(0, cache.size());
        assertNull(cache.get("k", 100L));
    }
}
