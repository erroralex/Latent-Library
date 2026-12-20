package com.nilsson.backend.service;

import com.nilsson.backend.repository.ImageRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Set;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Comprehensive test suite for the {@link IndexingService}, validating the background image indexing
 * and library reconciliation engine.
 * <p>
 * This class utilizes Mockito for dependency isolation and JUnit 5's {@code @TempDir} for safe,
 * platform-independent file system simulation. It ensures that the service correctly handles:
 * <ul>
 *   <li><b>Parallel Indexing:</b> Verifies that multiple images are processed concurrently,
 *   metadata is extracted, and thumbnails are preloaded.</li>
 *   <li><b>Library Reconciliation:</b> Validates the synchronization logic that removes obsolete
 *   database records (ghost files) and marks unreachable directories as missing.</li>
 *   <li><b>Task Cancellation:</b> Ensures that ongoing indexing operations can be gracefully
 *   interrupted, preventing resource leaks and ensuring thread safety.</li>
 * </ul>
 * The tests are designed to run in a local-first environment, simulating various file system
 * states to guarantee the integrity of the image library's persistent state.
 */
@ExtendWith(MockitoExtension.class)
class IndexingServiceTest {

    @Mock
    private ImageRepository imageRepo;
    @Mock
    private MetadataService metaService;
    @Mock
    private UserDataManager dataManager;
    @Mock
    private PathService pathService;
    @Mock
    private ThumbnailService thumbnailService;
    @Mock
    private DHashService dHashService;
    @Mock
    private IndexingStatusTracker statusTracker;

    private IndexingService indexingService;

    @BeforeEach
    void setUp() {
        indexingService = new IndexingService(
                imageRepo, metaService, dataManager, pathService, thumbnailService, dHashService, statusTracker,
                500, 5000
        );
    }

    @Test
    void indexFolder_ShouldProcessImages(@TempDir Path tempDir) throws IOException, InterruptedException {
        File imageFile = tempDir.resolve("test.jpg").toFile();
        assertTrue(imageFile.createNewFile());

        when(metaService.getExtractedData(any())).thenReturn(Map.of("Model", "TestModel"));
        when(thumbnailService.index(eq(imageFile), any())).thenReturn(12345L);

        indexingService.indexFolder(tempDir.toFile());

        verify(dataManager, timeout(5000)).cacheMetadata(eq(imageFile), any(), eq(12345L));
        verify(thumbnailService, timeout(5000)).preloadCache(eq(List.of(imageFile)), anyLong());
    }

    @Test
    void indexFolder_ShouldIndexTheRest_WhenASubfolderCannotBeRead(@TempDir Path tempDir) throws Exception {
        File top = Files.createFile(tempDir.resolve("top.png")).toFile();
        Path locked = Files.createDirectory(tempDir.resolve("locked"));
        Path open = Files.createDirectory(tempDir.resolve("open"));
        File nested = Files.createFile(open.resolve("nested.png")).toFile();

        try (AutoCloseable ignored = denyListing(locked)) {
            assumeTrue(cannotList(locked), "this user can read any folder");

            indexingService.indexFolder(tempDir.toFile(), true);
        }

        verify(dataManager).register(top);
        verify(dataManager).register(nested);
        verify(statusTracker).startNewScan(2);
    }

    /** Takes away the right to list the folder, until closed. */
    private static AutoCloseable denyListing(Path folder) throws IOException {
        AclFileAttributeView acl = Files.getFileAttributeView(folder, AclFileAttributeView.class);
        if (acl == null) {
            Set<PosixFilePermission> before = Files.getPosixFilePermissions(folder);
            Files.setPosixFilePermissions(folder, Set.of());
            return () -> Files.setPosixFilePermissions(folder, before);
        }
        List<AclEntry> before = acl.getAcl();
        List<AclEntry> denied = new ArrayList<>(before);
        denied.add(0, AclEntry.newBuilder()
                .setType(AclEntryType.DENY)
                .setPrincipal(acl.getOwner())
                .setPermissions(AclEntryPermission.LIST_DIRECTORY)
                .build());
        acl.setAcl(denied);
        return () -> acl.setAcl(before);
    }

    private static boolean cannotList(Path folder) {
        try (var entries = Files.list(folder)) {
            return false;
        } catch (IOException e) {
            return true;
        }
    }

    @Test
    void indexFolder_ShouldRegisterAndCountTheFilesBeforeReturning(@TempDir Path tempDir) throws Exception {
        File image = Files.createFile(tempDir.resolve("new.png")).toFile();
        CountDownLatch release = new CountDownLatch(1);
        when(metaService.getExtractedData(image)).thenAnswer(inv -> {
            release.await(5, TimeUnit.SECONDS);
            return Map.of();
        });

        indexingService.indexFolder(tempDir.toFile());

        verify(dataManager).register(image);
        verify(statusTracker).startNewScan(1);
        verify(statusTracker, never()).finishScan(anyLong());
        release.countDown();
        verify(statusTracker, timeout(5000)).finishScan(anyLong());
    }

    @Test
    void overlappingScans_ShouldReadAFileOnce(@TempDir Path tempDir) {
        File image = tempDir.resolve("shared.png").toFile();
        CountDownLatch release = new CountDownLatch(1);
        when(metaService.getExtractedData(image)).thenAnswer(inv -> {
            release.await(5, TimeUnit.SECONDS);
            return Map.of();
        });

        var first = indexingService.startIndexing(List.of(image), 1L);
        var second = indexingService.startIndexing(List.of(image), 2L);
        assertFalse(second.isDone(), "The second scan must wait for the first one's read");
        release.countDown();
        first.join();
        second.join();

        verify(metaService, times(1)).getExtractedData(image);
        verify(statusTracker).incrementProcessed(2L);
    }

    @Test
    void startIndexing_ShouldSkipAFileReadSinceItWasListed() {
        File image = new File("read.png");
        when(dataManager.hasCachedMetadata(image)).thenReturn(true);

        indexingService.startIndexing(List.of(image), 1L).join();

        verify(metaService, never()).getExtractedData(any());
    }

    @Test
    void startIndexing_ShouldReadInParallelAndWriteOneAtATime() {
        List<File> files = List.of(new File("a.png"), new File("b.png"));
        CountDownLatch bothReading = new CountDownLatch(2);
        when(metaService.getExtractedData(any())).thenAnswer(inv -> {
            bothReading.countDown();
            assertTrue(bothReading.await(5, TimeUnit.SECONDS), "Files were read one after the other");
            return Map.of();
        });
        AtomicInteger writing = new AtomicInteger();
        AtomicInteger most = new AtomicInteger();
        doAnswer(inv -> {
            most.accumulateAndGet(writing.incrementAndGet(), Math::max);
            Thread.sleep(50);
            writing.decrementAndGet();
            return null;
        }).when(dataManager).cacheMetadata(any(), any(), anyLong());

        indexingService.startIndexing(files, 1L).join();

        verify(dataManager, times(2)).cacheMetadata(any(), any(), anyLong());
        assertEquals(1, most.get());
    }

    @Test
    void startIndexing_ShouldFinishTheScan_WhenAFileThrowsAnError(@TempDir Path tempDir) {
        File broken = tempDir.resolve("broken.png").toFile();
        File fine = tempDir.resolve("fine.png").toFile();
        when(metaService.getExtractedData(broken)).thenThrow(new StackOverflowError());
        when(metaService.getExtractedData(fine)).thenReturn(Map.of());

        indexingService.startIndexing(List.of(broken, fine), 1L);

        verify(statusTracker, timeout(5000)).finishScan(1L);
        verify(dataManager).cacheMetadata(eq(fine), any(), anyLong());
    }

    @Test
    void reconcileLibrary_ShouldRemoveGhostRecords(@TempDir Path tempDir) {
        File existingDir = tempDir.toFile();
        String ghostPath = new File(existingDir, "ghost.png").getAbsolutePath().replace("\\", "/");

        when(dataManager.getLastFolder()).thenReturn(null);

        doAnswer(invocation -> {
            java.util.function.Consumer<String> consumer = invocation.getArgument(0);
            consumer.accept(ghostPath);
            return null;
        }).when(imageRepo).forEachFilePath(any());

        when(pathService.resolve(ghostPath)).thenReturn(new File(ghostPath));

        indexingService.reconcileLibrary();

        try {
            Thread.sleep(200);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        verify(imageRepo).deleteByPath(ghostPath);
    }

    @Test
    void reconcileLibrary_ShouldMarkAsMissingIfFolderIsGone() {
        String missingFolderPath = "/missing/drive/img.png";
        when(dataManager.getLastFolder()).thenReturn(null);

        doAnswer(invocation -> {
            java.util.function.Consumer<String> consumer = invocation.getArgument(0);
            consumer.accept(missingFolderPath);
            return null;
        }).when(imageRepo).forEachFilePath(any());

        when(pathService.resolve(missingFolderPath)).thenReturn(new File(missingFolderPath));

        indexingService.reconcileLibrary();

        try {
            Thread.sleep(200);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        verify(imageRepo).setMissing(missingFolderPath, true);
        verify(imageRepo, never()).deleteByPath(anyString());
    }

    @Test
    void stopWatching_ShouldTerminateWatcher_NotResurrectIt(@TempDir Path tempDir) throws Exception {
        // A watcher blocked in take() is stopped by interrupting it. InterruptedException clears the
        // interrupt flag, so a loop guarded only by isInterrupted() used to fall through, build a
        // fresh WatchService and keep running forever - one leaked watcher per folder navigation.
        IndexingService service = watcherService();
        CountDownLatch fired = new CountDownLatch(1);

        service.startWatching(tempDir.toFile(), event -> fired.countDown());
        Thread.sleep(300);

        service.stopWatching();
        Thread.sleep(300);

        Files.write(tempDir.resolve("created.png"), new byte[]{1, 2, 3, 4});

        assertFalse(fired.await(1500, TimeUnit.MILLISECONDS),
                "A watcher was still processing events after stopWatching() - the watcher leaked");
    }

    @Test
    void startWatching_Concurrently_ShouldNotLeakWatchers(@TempDir Path tempDir) throws Exception {
        // Overlapping /library/scan calls each call startWatching. Interleaved stop/start used to
        // leave a watcher that was never recorded in the field, so it was never interrupted.
        IndexingService service = watcherService();
        CountDownLatch fired = new CountDownLatch(1);

        int threads = 8;
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        for (int i = 0; i < threads; i++) {
            new Thread(() -> {
                try {
                    start.await();
                    service.startWatching(tempDir.toFile(), event -> fired.countDown());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            }).start();
        }
        start.countDown();
        assertTrue(done.await(5, TimeUnit.SECONDS), "Test threads did not finish");
        Thread.sleep(300);

        service.stopWatching();
        Thread.sleep(300);

        Files.write(tempDir.resolve("created.png"), new byte[]{1, 2, 3, 4});

        assertFalse(fired.await(1500, TimeUnit.MILLISECONDS),
                "A watcher survived stopWatching() - concurrent startWatching calls leaked a watcher");
    }

    /** Same collaborators, but with short debounce/retry delays so watcher timing is testable. */
    private IndexingService watcherService() {
        return new IndexingService(
                imageRepo, metaService, dataManager, pathService, thumbnailService, dHashService, statusTracker,
                50, 50
        );
    }

    @Test
    void cancel_ShouldStopOngoingIndexing() throws InterruptedException {
        List<File> files = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            files.add(new File("dummy_" + i + ".png"));
        }

        lenient().when(metaService.getExtractedData(any())).thenAnswer(inv -> {
            Thread.sleep(50);
            return Map.of();
        });

        indexingService.startIndexing(files, 1L);

        Thread.sleep(100);

        indexingService.cancel();

        Thread.sleep(200);

        verify(dataManager, atMost(3 * Runtime.getRuntime().availableProcessors())).cacheMetadata(any(), any(), anyLong());
    }

    @Test
    void indexFolder_ShouldRefreshStatsOfIndexedFiles(@TempDir Path tempDir) throws IOException {
        File imageFile = tempDir.resolve("known.jpg").toFile();
        assertTrue(imageFile.createNewFile());
        when(pathService.getNormalizedAbsolutePath(any(File.class))).thenReturn("known.jpg");
        when(dataManager.getExcludedPaths()).thenReturn(java.util.List.of());
        when(dataManager.hasCachedMetadata(imageFile)).thenReturn(true);

        indexingService.indexFolder(tempDir.toFile());

        org.mockito.Mockito.verify(dataManager, org.mockito.Mockito.timeout(5000)).recordFileStats(imageFile);
    }

    @Test
    void watcher_ShouldRegisterNewImagesAndRemoveDeletedOnes(@TempDir Path tempDir) throws Exception {
        org.mockito.Mockito.lenient().when(pathService.getNormalizedAbsolutePath(any(File.class)))
                .thenAnswer(inv -> inv.<File>getArgument(0).getName());
        CountDownLatch created = new CountDownLatch(1);
        CountDownLatch deleted = new CountDownLatch(1);
        List<String> seen = new java.util.concurrent.CopyOnWriteArrayList<>();

        IndexingService service = watcherService();
        service.startWatching(tempDir.toFile(), event -> {
            seen.add(event.file().getName());
            (event.type() == IndexingService.ChangeType.CREATED ? created : deleted).countDown();
        });
        try {
            Path notes = tempDir.resolve("notes.txt");
            Path image = tempDir.resolve("new.png");
            // Registration happens on the watcher thread, so write again until it is noticed.
            for (int attempt = 0; attempt < 30 && created.getCount() > 0; attempt++) {
                Files.write(notes, new byte[]{1});
                Files.write(image, new byte[]{1, 2, 3, 4});
                created.await(300, TimeUnit.MILLISECONDS);
            }
            assertTrue(created.await(1, TimeUnit.SECONDS), "No create event");
            org.mockito.Mockito.verify(dataManager, org.mockito.Mockito.atLeastOnce())
                    .cacheMetadata(org.mockito.ArgumentMatchers.eq(image.toFile()), any(), anyLong());

            Files.delete(image);
            assertTrue(deleted.await(10, TimeUnit.SECONDS), "No delete event");
            org.mockito.Mockito.verify(imageRepo, org.mockito.Mockito.atLeastOnce()).deleteByPath("new.png");
            org.junit.jupiter.api.Assertions.assertFalse(seen.contains("notes.txt"), "Non-images must be ignored");
        } finally {
            service.stopWatching();
        }
    }
}
