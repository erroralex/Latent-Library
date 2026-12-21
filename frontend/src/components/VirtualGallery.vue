<script setup>
/**
 * @file VirtualGallery.vue
 * @description A high-performance, grid-based image gallery component utilizing windowed rendering and infinite loading.
 *
 * Only the rows near the viewport are mounted. All rows have the same height, so the rows that
 * are not mounted are replaced by empty space of exactly their size and the scrollbar always
 * covers the whole loaded list (see composables/galleryWindow.js).
 *
 * Key functionalities:
 * - **Windowed Rendering:** Mounts the visible rows plus one viewport above and below.
 * - **Throttled Scroll Tracking:** Uses requestAnimationFrame to follow the scroll position.
 * - **Dynamic Grid:** Automatically adjusts the number of columns based on container width and card size.
 * - **Infinite Loading:** Preserves Intersection Observer logic to trigger `loadMoreImages()` at the bottom of the scrollable area.
 * - **Multi-Selection:** Supports Shift+Click and Ctrl+Click for batch operations.
 */
import {ref, computed, onMounted, onUnmounted, watch, nextTick} from 'vue';
import {useBrowserStore} from '@/stores/browser';
import {galleryWindow, scrollTopToReveal} from '@/composables/galleryWindow';
import ImageCard from '@/components/ImageCard.vue';
import {Loader2, Images} from 'lucide-vue-next';

const ROW_GAP = 8;

const store = useBrowserStore();
const galleryContainer = ref(null);
const grid = ref(null);
const observerTarget = ref(null);
const gridCols = ref(4);

const scrollTop = ref(0);
const viewportHeight = ref(0);
let rafHandle = null;

const readScrollPosition = () => {
  if (!galleryContainer.value) return;
  scrollTop.value = galleryContainer.value.scrollTop;
  viewportHeight.value = galleryContainer.value.clientHeight;
};

/** Follows the scroll position at most once per frame. */
const onScroll = () => {
  if (rafHandle) return;
  rafHandle = requestAnimationFrame(() => {
    rafHandle = null;
    readScrollPosition();
  });
};

const rowWindow = computed(() => galleryWindow({
  scrollTop: scrollTop.value,
  viewportHeight: viewportHeight.value,
  count: store.files.length,
  cols: gridCols.value,
  cardSize: store.cardSize,
  gap: ROW_GAP
}));

// Separate numbers, so that scrolling within a row does not render anything.
const startRow = computed(() => rowWindow.value.startRow);
const endRow = computed(() => rowWindow.value.endRow);
const totalHeight = computed(() => rowWindow.value.totalHeight);

const visibleRows = computed(() => {
  const rows = [];
  for (let index = startRow.value; index < endRow.value; index++) {
    rows.push({index, files: store.files.slice(index * gridCols.value, (index + 1) * gridCols.value)});
  }
  return rows;
});

const updateGridCols = () => {
  if (!galleryContainer.value) return;
  const containerWidth = galleryContainer.value.clientWidth;
  const cardWidth = store.cardSize + 16;
  const cols = Math.floor(containerWidth / cardWidth) || 1;
  if (gridCols.value !== cols) {
    gridCols.value = cols;
  }
};

watch(() => store.cardSize, () => {
  updateGridCols();
});

let observer;
let resizeObserver;

const setupObserver = () => {
  if (observer) observer.disconnect();

  observer = new IntersectionObserver((entries) => {
    const target = entries[0];
    if (target.isIntersecting && store.hasMore && !store.isFetchingMore && !store.isLoading) {
      store.loadMoreImages();
    }
  }, {
    root: galleryContainer.value,
    rootMargin: '400px',
    threshold: 0.1
  });

  if (observerTarget.value) {
    observer.observe(observerTarget.value);
  }
};

onMounted(() => {
  updateGridCols();
  readScrollPosition();

  resizeObserver = new ResizeObserver(() => {
    updateGridCols();
    readScrollPosition();
  });
  if (galleryContainer.value) {
    resizeObserver.observe(galleryContainer.value);
  }

  window.addEventListener('resize', updateGridCols);

  nextTick(() => {
    setupObserver();
  });
});

onUnmounted(() => {
  window.removeEventListener('resize', updateGridCols);
  if (resizeObserver) resizeObserver.disconnect();
  if (observer) observer.disconnect();
  if (rafHandle) cancelAnimationFrame(rafHandle);
});

watch(() => store.files.length, () => {
  nextTick(() => {
    if (observerTarget.value && observer) {
      observer.unobserve(observerTarget.value);
      observer.observe(observerTarget.value);
    }
  });
});

const handleGalleryItemClick = (file, event) => {
  const multiSelect = event.ctrlKey || event.metaKey;
  const rangeSelect = event.shiftKey;
  store.selectFile(file, multiSelect, rangeSelect);
};

const handleGalleryItemDoubleClick = (file) => {
  store.selectFile(file);
  store.setViewMode('browser');
  store.setSidebarOpen(true);
};

const emit = defineEmits(['contextmenu']);

const onImageContextMenu = (payload) => {
  if (!store.selectedFiles.has(payload.file.path)) {
    store.selectFile(payload.file);
  }
  emit('contextmenu', payload);
};

watch(() => store.selectedFile, (newPath) => {
  if (!newPath || !galleryContainer.value) return;

  const selectedIndex = store.files.findIndex(f => f.path === newPath);
  if (selectedIndex === -1) return;

  nextTick(() => {
    const container = galleryContainer.value;
    if (!container || !grid.value) return;

    const gridTop = grid.value.offsetTop;
    const current = container.scrollTop - gridTop;
    const target = scrollTopToReveal({
      index: selectedIndex,
      scrollTop: current,
      viewportHeight: container.clientHeight,
      cols: gridCols.value,
      cardSize: store.cardSize,
      gap: ROW_GAP
    });
    if (target !== current) container.scrollTop = target + gridTop;
  });
});

defineExpose({ gridCols });
</script>

<template>
  <div class="h-full overflow-y-auto relative p-3 gallery-bg custom-scrollbar"
       ref="galleryContainer"
       @scroll="onScroll">

    <div ref="grid" class="relative" :style="{ height: totalHeight + 'px' }">
      <div v-for="row in visibleRows" :key="row.index"
           class="gallery-row flex justify-content-center"
           :style="{ top: row.index * (store.cardSize + ROW_GAP) + 'px', gap: ROW_GAP + 'px' }">
        <div v-for="file in row.files" :key="file.path"
             :style="{ width: store.cardSize + 'px', height: store.cardSize + 'px' }"
             class="image-card-wrapper transition-all transition-duration-100"
             :class="{ 'outline-active': store.selectedFiles.has(file.path) }"
             @click="handleGalleryItemClick(file, $event)"
             @dblclick="handleGalleryItemDoubleClick(file)">

          <ImageCard :file="file" @contextmenu="onImageContextMenu"/>

        </div>
        <div v-for="n in (gridCols - row.files.length)"
             :key="'spacer-' + n"
             :style="{ width: store.cardSize + 'px' }">
        </div>
      </div>
    </div>

    <div ref="observerTarget" class="h-4rem w-full flex align-items-center justify-content-center mt-4">
      <Loader2 v-if="store.isFetchingMore" :size="24" class="text-gray-500 icon-spin" />
      <span v-else-if="!store.hasMore && store.files.length > 0" class="text-gray-600 text-sm">End of library</span>
    </div>

    <div v-if="store.files.length === 0 && !store.isLoading" class="text-center p-5 text-gray-500 h-full flex align-items-center justify-content-center">
      <div class="flex flex-column align-items-center gap-3">
        <Images :size="36" />
        <span>No images found in this folder.</span>
      </div>
    </div>
  </div>
</template>

<style scoped>
.gallery-bg {
  background: transparent;
}

.gallery-row {
  position: absolute;
  left: 0;
  right: 0;
}

.image-card-wrapper {
  position: relative;
  border-radius: var(--radius-md, 8px);
  overflow: hidden;
  cursor: pointer;
}

.outline-active {
  position: relative;
  z-index: 1;
  outline: var(--border-width-strong, 2px) solid var(--color-accent-primary, #4FD8D0);
  outline-offset: 2px;
  box-shadow: var(--glow-primary, 0 0 0 3px rgba(79, 216, 208, 0.16));
}

.icon-spin {
  animation: spin 1s linear infinite;
}

@keyframes spin {
  from { transform: rotate(0deg); }
  to { transform: rotate(360deg); }
}
</style>
