package com.nilsson.backend.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class IndexingStatusTrackerTest {

    @Test
    void anOlderScanEndingDoesNotEndTheNewerOne() {
        IndexingStatusTracker tracker = new IndexingStatusTracker();
        long older = tracker.startNewScan(1);
        long newer = tracker.startNewScan(2);

        tracker.finishScan(older);
        assertTrue(tracker.getStatus().isIndexing());

        tracker.finishScan(newer);
        assertFalse(tracker.getStatus().isIndexing());
    }
}
