package com.nilsson.backend.service;

import com.nilsson.backend.exception.ApplicationException;
import com.nilsson.backend.repository.ImageRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Service responsible for background image indexing, library reconciliation, and real-time file system monitoring.
 * <p>
 * This service manages the discovery and synchronization of image files within the user's library. It
 * performs deep indexing of folders, extracting metadata and generating thumbnails on a fixed pool
 * of threads. It also implements a robust file system watcher to detect and react to changes
 * (creations, deletions, modifications) in the currently active directory.
 * <p>
 * Key Responsibilities:
 * <ul>
 *   <li><b>Library Reconciliation:</b> Marks files that are gone as missing, and unmarks those that
 *   return, without ever deleting a row.</li>
 *   <li><b>Parallel Indexing:</b> Registers a folder's files before returning, then reads each new
 *   one once, with a single decode for its perceptual hash and thumbnail.</li>
 *   <li><b>File System Monitoring:</b> Implements a debounced {@link WatchService} to provide real-time
 *   updates to the library as files are added or removed.</li>
 *   <li><b>Progress Tracking:</b> Updates the {@link IndexingStatusTracker} to provide real-time feedback to the UI.</li>
 * </ul>
 */
@Service
public class IndexingService {

    private static final Logger logger = LoggerFactory.getLogger(IndexingService.class);
    private static final int RECONCILE_BATCH = 500;

    private final long debounceDelayMs;
    private final long watchRetryDelayMs;

    private final ImageRepository imageRepo;
    private final MetadataService metaService;
    private final UserDataManager dataManager;
    private final PathService pathService;
    private final ThumbnailService thumbnailService;
    private final ExecutorService executor;
    private final ExecutorService readers;
    private final ScheduledExecutorService scheduler;
    private final DHashService dHashService;
    private final IndexingStatusTracker statusTracker;

    private WatchService watchService;
    private Thread watchThread;
    private final Map<String, Long> pendingEvents = new ConcurrentHashMap<>();

    /** The files being read or queued for it. */
    private final Map<File, CompletableFuture<Void>> claims = new ConcurrentHashMap<>();
    /** Raised to drop the queued reads. */
    private final AtomicLong generation = new AtomicLong();
    private final ReentrantLock writeLock = new ReentrantLock();

    public IndexingService(ImageRepository imageRepo,
                           MetadataService metaService,
                           UserDataManager dataManager,
                           PathService pathService,
                           ThumbnailService thumbnailService,
                           DHashService dHashService,
                           IndexingStatusTracker statusTracker,
                           @Value("${app.indexing.debounce-ms:500}") long debounceDelayMs,
                           @Value("${app.indexing.watch-retry-ms:5000}") long watchRetryDelayMs) {
        this.imageRepo = imageRepo;
        this.metaService = metaService;
        this.dataManager = dataManager;
        this.pathService = pathService;
        this.thumbnailService = thumbnailService;
        this.dHashService = dHashService;
        this.statusTracker = statusTracker;
        this.debounceDelayMs = debounceDelayMs;
        this.watchRetryDelayMs = watchRetryDelayMs;
        this.executor = Executors.newVirtualThreadPerTaskExecutor();
        // Platform threads: decoding is CPU work and would starve the virtual threads' carriers.
        this.readers = Executors.newFixedThreadPool(
                Math.max(2, Runtime.getRuntime().availableProcessors() - 2),
                Thread.ofPlatform().name("indexer-", 0).daemon().factory());
        this.scheduler = Executors.newSingleThreadScheduledExecutor();
    }

    public void cancel() {
        stopWatching();
        scheduler.shutdownNow();
        generation.incrementAndGet();
        claims.clear();
        statusTracker.finishScan();
    }

    /** Off the startup thread: a library on a slow or absent drive takes long to look through. */
    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        executor.submit(() -> {
            try {
                reconcileLibrary();
            } catch (Exception e) {
                logger.warn("Looking for missing files stopped, will retry at next start", e);
            }
        });
    }

    /**
     * Marks the rows whose file is gone, and brings back those whose file has returned. Rows are
     * never deleted, so ratings, tags and collections survive an unplugged drive.
     */
    public void reconcileLibrary() {
        Map<File, Boolean> folders = new HashMap<>();
        int marked = 0;
        int returned = 0;
        int lastId = 0;
        List<ImageRepository.TrackedFile> batch;

        while (!(batch = imageRepo.findTrackedFiles(lastId, RECONCILE_BATCH)).isEmpty()) {
            for (ImageRepository.TrackedFile row : batch) {
                lastId = row.id();
                Presence change = reconcile(row, folders);
                if (change == Presence.GONE) marked++;
                else if (change == Presence.RETURNED) returned++;
            }
        }

        if (marked > 0 || returned > 0) {
            logger.info("Missing files: {} newly gone, {} returned", marked, returned);
        }
    }

    /**
     * Reads every file in the library again and replaces what was read from it before. Ratings,
     * tags, notes and collections are not read from files and stay. A file that is not there is
     * skipped, so it keeps its metadata. The future ends when all files have been read.
     */
    public CompletableFuture<Void> reindexLibrary() {
        List<String> excludedPaths = dataManager.getExcludedPaths();
        List<File> files = new ArrayList<>();
        int lastId = 0;
        List<ImageRepository.TrackedFile> batch;

        while (!(batch = imageRepo.findTrackedFiles(lastId, RECONCILE_BATCH)).isEmpty()) {
            for (ImageRepository.TrackedFile row : batch) {
                lastId = row.id();
                File file = pathService.resolve(row.path());
                if (file.isFile() && !PathService.isExcluded(row.path(), excludedPaths)) {
                    files.add(file);
                }
            }
        }

        logger.info("Re-reading {} files", files.size());
        return readInBackground(files, new HashSet<>(files), statusTracker.startNewScan(files.size()));
    }

    /** How a file's presence differs from what its row says. */
    private enum Presence {
        UNCHANGED, GONE, RETURNED
    }

    /** Brings one row up to date. {@code folders} remembers which folders are there. */
    private Presence reconcile(ImageRepository.TrackedFile row, Map<File, Boolean> folders) {
        try {
            File file = pathService.resolve(row.path());
            File parent = file.getParentFile();
            // One look at an absent folder spares one for each file in it.
            boolean present = (parent == null || folders.computeIfAbsent(parent, File::isDirectory))
                    && file.isFile();
            if (!present && !row.missing()) {
                imageRepo.setMissing(row.path(), true);
                return Presence.GONE;
            }
            if (present && row.missing()) {
                restore(file);
                claimAndRead(file, true);
                return Presence.RETURNED;
            }
        } catch (Exception e) {
            logger.warn("Could not check for the file: {}", row.path(), e);
        }
        return Presence.UNCHANGED;
    }

    /** Unmarks a file that is back. The hash comes first: if it fails, the file stays marked. */
    private void restore(File file) {
        dataManager.refreshHash(file);
        imageRepo.setMissing(pathService.getNormalizedAbsolutePath(file), false);
    }

    public void indexFolder(File folder) {
        indexFolder(folder, false);
    }

    public void indexFolder(File folder, boolean recursive) {
        if (folder == null || !folder.isDirectory()) return;

        String folderPath = pathService.getNormalizedAbsolutePath(folder);
        List<String> excludedPaths = dataManager.getExcludedPaths();
        if (PathService.isExcluded(folderPath, excludedPaths)) return;

        logger.info("Indexing folder: {} (Recursive: {})", folder.getName(), recursive);

        long turn = thumbnailService.newPreloadTurn();
        List<File> allFiles;
        try {
            allFiles = findImages(folder, recursive, excludedPaths);
        } catch (IOException | UncheckedIOException e) {
            logger.error("Failed to scan folder: {}", folder.getAbsolutePath(), e);
            statusTracker.finishScan();
            return;
        }

        // Registered and counted before returning, so that the caller's listing has the files
        // and the first status poll cannot miss the scan.
        List<File> pending = new ArrayList<>();
        Set<File> returned = new HashSet<>();
        for (File file : allFiles) {
            try {
                String path = pathService.getNormalizedAbsolutePath(file);
                dataManager.register(file);
                // Catches edits made while the app was closed.
                dataManager.recordFileStats(file);
                if (imageRepo.isMissing(path)) {
                    restore(file);
                    returned.add(file);
                    pending.add(file);
                } else if (!dataManager.hasCachedMetadata(file)) {
                    pending.add(file);
                }
            } catch (Exception e) {
                logger.warn("Failed to register file: {}", file.getAbsolutePath(), e);
            }
        }

        readInBackground(pending, returned, statusTracker.startNewScan(pending.size()))
                // Its own thread: making thumbnails ahead must not hold up the caller.
                .thenRunAsync(() -> thumbnailService.preloadCache(allFiles, turn), executor);
    }

    private List<File> findImages(File folder, boolean recursive, List<String> excludedPaths) throws IOException {
        List<File> found = new ArrayList<>();
        if (recursive) {
            Files.walkFileTree(folder.toPath(), new SimpleFileVisitor<Path>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (isImageFile(file.toFile())) {
                        found.add(file.toFile());
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    String dirPath = pathService.getNormalizedAbsolutePath(dir.toFile());
                    if (PathService.isExcluded(dirPath, excludedPaths)) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    return FileVisitResult.CONTINUE;
                }

                // One unreadable folder or file must not end the whole scan.
                @Override
                public FileVisitResult visitFileFailed(Path file, IOException e) {
                    logger.warn("Cannot read, skipped: {}", file, e);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path dir, IOException e) {
                    if (e != null) {
                        logger.warn("Folder only partly read: {}", dir, e);
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
        } else {
            try (Stream<Path> stream = Files.list(folder.toPath())) {
                stream.filter(path -> isImageFile(path.toFile()))
                        .forEach(path -> found.add(path.toFile()));
            }
        }
        return found;
    }

    /** Reads the files' metadata on the indexing threads; the future ends with the scan. */
    public CompletableFuture<Void> startIndexing(List<File> files, long scanId) {
        return readInBackground(files, Set.of(), scanId);
    }

    /** {@code stale} are files to read even though something is stored about them. */
    private CompletableFuture<Void> readInBackground(List<File> files, Set<File> stale, long scanId) {
        CompletableFuture<?>[] reads = files.stream()
                .map(file -> claimAndRead(file, stale.contains(file))
                        .thenRun(() -> statusTracker.incrementProcessed(scanId)))
                .toArray(CompletableFuture[]::new);
        return CompletableFuture.allOf(reads).whenComplete((ignored, error) -> statusTracker.finishScan(scanId));
    }

    /** One read per file at a time: a second scan waits for the first one's. */
    private CompletableFuture<Void> claimAndRead(File file, boolean again) {
        long queuedIn = generation.get();
        CompletableFuture<Void> mine = new CompletableFuture<>();
        CompletableFuture<Void> running = claims.putIfAbsent(file, mine);
        if (running != null) return running;

        readers.execute(() -> {
            try {
                // Not if cancelled, or if a scan that ended after this one listed the file read it.
                if (queuedIn == generation.get() && (again || !dataManager.hasCachedMetadata(file))) {
                    readFile(file);
                }
            } catch (Throwable e) {
                // An Error from one file, such as a stack overflow, must not end the whole scan.
                logger.warn("Failed to index file: {}", file.getAbsolutePath(), e);
            } finally {
                claims.remove(file, mine);
                mine.complete(null);
            }
        });
        return mine;
    }

    private void readFile(File file) {
        Map<String, String> meta = metaService.getExtractedData(file);
        long dHash = thumbnailService.index(file, dHashService::calculateDHash);
        // One writer at a time: SQLite has one, and the rest would only wait on its lock.
        writeLock.lock();
        try {
            dataManager.cacheMetadata(file, meta, dHash);
        } finally {
            writeLock.unlock();
        }
    }

    /**
     * Starts watching a directory, replacing any watcher already running.
     * <p>
     * Synchronized with {@link #stopWatching()} because overlapping folder scans call this
     * concurrently: interleaved stop/start calls could otherwise publish two watchers while only
     * the last one was recorded in {@code watchThread}, leaving the other running for the lifetime
     * of the process.
     */
    public synchronized void startWatching(File directory, Consumer<FileChangeEvent> listener) {
        stopWatching();
        if (directory == null || !directory.exists() || !directory.isDirectory()) return;

        watchThread = Thread.ofVirtual()
                .name("Folder-Watcher-" + directory.getName())
                .start(() -> watchLoop(directory, listener));
    }

    public synchronized void stopWatching() {
        if (watchThread != null) {
            watchThread.interrupt();
            watchThread = null;
        }
        closeWatchService();
        pendingEvents.clear();
    }

    private void closeWatchService() {
        if (watchService != null) {
            try {
                watchService.close();
            } catch (IOException ignored) {
                // Suppress exception on closing WatchService during cleanup
            }
            watchService = null;
        }
    }

    private void watchLoop(File directory, Consumer<FileChangeEvent> listener) {
        boolean watching = true;
        while (watching && !Thread.currentThread().isInterrupted()) {
            watching = watchOnce(directory, listener);
        }
    }

    /** Waits for one batch of changes. False ends the watch. */
    private boolean watchOnce(File directory, Consumer<FileChangeEvent> listener) {
        try {
            if (watchService == null) {
                this.watchService = FileSystems.getDefault().newWatchService();
                directory.toPath().register(watchService, StandardWatchEventKinds.ENTRY_CREATE, StandardWatchEventKinds.ENTRY_DELETE, StandardWatchEventKinds.ENTRY_MODIFY);
            }

            WatchKey key = watchService.take();
            long now = System.currentTimeMillis();

            for (WatchEvent<?> event : key.pollEvents()) {
                if (event.kind() != StandardWatchEventKinds.OVERFLOW) {
                    debounce(directory, event, now, listener);
                }
            }
            return key.reset();
        } catch (InterruptedException e) {
            // take() throwing InterruptedException CLEARS the interrupt flag, so the loop
            // condition alone would not see the stop request and the watcher would rebuild its
            // WatchService and run forever. Restore the flag and terminate.
            Thread.currentThread().interrupt();
            return false;
        } catch (ClosedWatchServiceException e) {
            // stopWatching() closed the service underneath us - that is the stop signal.
            return false;
        } catch (Exception e) {
            logger.warn("Folder watch on {} failed, retrying in {}ms: {}",
                    directory.getName(), watchRetryDelayMs, e.toString());
            closeWatchService();
            return waitBeforeRetry();
        }
    }

    /** False if the wait was interrupted, which also ends the watch. */
    private boolean waitBeforeRetry() {
        try {
            Thread.sleep(watchRetryDelayMs);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** Handles the change once no newer one has arrived for the same file and kind. */
    private void debounce(File directory, WatchEvent<?> event, long now, Consumer<FileChangeEvent> listener) {
        Path fileName = (Path) event.context();
        File file = directory.toPath().resolve(fileName).toFile();
        if (!isImageFile(file)) return;

        String eventKey = file.getAbsolutePath() + "_" + event.kind().name();
        if (pendingEvents.containsKey(eventKey) && (now - pendingEvents.get(eventKey) < debounceDelayMs)) return;

        pendingEvents.put(eventKey, now);
        scheduler.schedule(() -> {
            if (pendingEvents.getOrDefault(eventKey, 0L) == now) {
                pendingEvents.remove(eventKey);
                processFileSystemEvent(event.kind(), file, listener);
            }
        }, debounceDelayMs, TimeUnit.MILLISECONDS);
    }

    private void processFileSystemEvent(WatchEvent.Kind<?> kind, File file, Consumer<FileChangeEvent> listener) {
        if (kind == StandardWatchEventKinds.ENTRY_CREATE || kind == StandardWatchEventKinds.ENTRY_MODIFY) {
            if (file.exists() && file.canRead() && file.length() > 0) {
                handleFileCreation(file);
                if (listener != null) listener.accept(new FileChangeEvent(file, ChangeType.CREATED));
            }
        } else if (kind == StandardWatchEventKinds.ENTRY_DELETE) {
            handleFileDeletion(file);
            if (listener != null) listener.accept(new FileChangeEvent(file, ChangeType.DELETED));
        }
    }

    private void handleFileCreation(File file) {
        try {
            if (imageRepo.isMissing(pathService.getNormalizedAbsolutePath(file))) {
                restore(file);
            }
            readFile(file);
        } catch (Exception e) {
            logger.error("Error processing new file: {}", file.getName(), e);
        }
    }

    private void handleFileDeletion(File file) {
        try {
            // Not if it was replaced in the meantime. A rename is a delete and a create, and
            // keeping the row lets the create follow it.
            if (!file.isFile()) {
                imageRepo.setMissing(pathService.getNormalizedAbsolutePath(file), true);
            }
        } catch (Exception e) {
            logger.error("Error processing deleted file: {}", file.getName(), e);
        }
    }

    private boolean isImageFile(File file) {
        String name = file.getName().toLowerCase();
        return name.endsWith(".png") || name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".webp");
    }

    public List<File> getImagesInFolder(File folder, boolean recursive, List<String> excludedPaths) {
        List<File> files = new ArrayList<>();
        String folderPath = pathService.getNormalizedAbsolutePath(folder);

        if (recursive) {
            try (Stream<Path> stream = Files.walk(folder.toPath())) {
                stream.filter(p -> !Files.isDirectory(p))
                      .filter(p -> !PathService.isExcluded(
                              pathService.getNormalizedAbsolutePath(p.toFile()), excludedPaths))
                      .map(Path::toFile)
                      .filter(this::isImageFile)
                      .forEach(files::add);
            } catch (IOException e) {
                throw new ApplicationException("Failed to walk directory recursively: " + folderPath, e);
            }
        } else {
            File[] directFiles = folder.listFiles((dir, name) -> isImageFile(new File(dir, name)));
            if (directFiles != null) {
                files.addAll(Arrays.asList(directFiles));
            }
        }

        files.sort(Comparator.comparingLong(File::lastModified).reversed());
        return files;
    }

    public enum ChangeType {CREATED, DELETED}

    public record FileChangeEvent(File file, ChangeType type) {
    }
}
