<script setup>
/**
 * @file BrowserToolbar.vue
 * @description The primary control interface for the Image Browser, providing tools for navigation, search, and advanced filtering.
 *
 * This component acts as the command center for the image exploration experience. It hosts
 * a variety of controls including view mode toggles, a global search bar with AI tag
 * integration, and dynamic metadata filters for Models, Samplers, LoRAs, and Ratings.
 *
 * Key functionalities:
 * - **View Orchestration:** Toggles between Gallery and Browser modes and provides a
 *   scaling slider for gallery thumbnails.
 * - **Advanced Search:** Implements a real-time search bar with an optional toggle
 *   to include AI-generated tags in the query results.
 * - **Dynamic Filtering:** Generates dropdown menus for technical metadata, allowing
 *   users to drill down into specific generation parameters.
 * - **Sidebar Controls:** Provides quick-access buttons to toggle the AI Auto-Tagger
 *   and Metadata sidebars.
 * - **State Integration:** Synchronizes all filter and search states with the global
 *   Pinia store to ensure consistent results across the application.
 * - **Hot Folder Controls:** Provides toggles for recursive subfolder scanning and
 *   the "Auto-Show Latest" mode for real-time generation monitoring.
 * - **Live Indexing Status:** Displays real-time progress of background indexing operations.
 */
import {useBrowserStore} from '@/stores/browser';
import Toolbar from 'primevue/toolbar';
import Button from 'primevue/button';
import InputText from 'primevue/inputtext';
import Chip from 'primevue/chip';
import LSlider from '@/components/ds/LSlider.vue';
import { ZoomIn, Tags, Network, Zap, LayoutGrid, Image, Folder, Search, X, Loader2, CheckCircle2, Info, Star } from 'lucide-vue-next';

import InputSwitch from 'primevue/inputswitch';
import Dropdown from 'primevue/dropdown';
import {useConfirm} from 'primevue/useconfirm';
import {onUnmounted} from 'vue';

const store = useBrowserStore();
const confirm = useConfirm();

const sortOptions = [
  {value: 'NEWEST', label: 'Newest'},
  {value: 'OLDEST', label: 'Oldest'},
  {value: 'NAME_ASC', label: 'Name A-Z'},
  {value: 'NAME_DESC', label: 'Name Z-A'},
  {value: 'LARGEST', label: 'Largest'},
  {value: 'SMALLEST', label: 'Smallest'}
];

const onSearch = (event) => {
  store.search(store.searchQuery, true);
  event.target.blur();
};

// PrimeVue puts focus back on a dropdown when it closes, which would keep the gallery's
// keyboard shortcuts off. Release it after mouse use; keyboard users keep their focus.
let usedPointer = false;
const releaseFocus = () => {
  if (usedPointer) document.activeElement?.blur();
};

const toggleSidebar = () => {
  store.toggleSidebar();
};

const toggleTagger = () => {
    store.toggleTagger();
};

const clearFilter = (type) => {
  store.setFilter(type, null);
};

const clearCollection = () => {
  store.clearCollection();
};

const isFilterActive = (val) => val && val !== 'All';

const refreshFilters = () => {
  store.loadFilters();
};

const toggleAiTags = () => {
    store.toggleIncludeAiTags();
};

const toggleRecursive = () => {
    if (!store.recursiveView) {
        confirm.require({
            message: 'Enabling recursive view will index and display all images in all subfolders. For large directories, this may take some time. Continue?',
            header: 'Include Subfolders',
            acceptClass: 'p-button-warning',
            accept: () => {
                store.toggleRecursiveView();
            }
        });
    } else {
        store.toggleRecursiveView();
    }
};

onUnmounted(() => {
    store.stopIndexingPoll();
});

</script>

<template>
  <Toolbar class="browser-toolbar-glass border-none p-2">
    <template #start>
        <div class="flex gap-2 align-items-center ml-2">
            <Button :class="[ store.isTaggerOpen ? 'text-primary' : 'text-secondary' ]"
                    class="p-button-rounded p-button-text"
                    @click="toggleTagger"
                    v-tooltip.bottom="'Toggle Auto-Tagger'"
                    v-if="store.viewMode === 'browser'">
              <template #icon><Tags :size="20" /></template>
            </Button>
        </div>
    </template>

    <template #center>
      <div class="flex flex-column align-items-center w-full">
          <!-- Breadcrumb Display -->
          <div v-if="store.formattedBreadcrumb" class="text-xs text-gray-400 mb-1 font-mono select-none">
              {{ store.formattedBreadcrumb }}
          </div>

          <div class="flex gap-2 align-items-center flex-wrap justify-content-center">
            <div v-if="store.viewMode === 'gallery'" class="flex gap-2 align-items-center mr-3">
              <ZoomIn :size="16" class="text-secondary" />
              <div style="width: 110px;">
                <LSlider v-model="store.cardSize" :min="100" :max="400" aria-label="Thumbnail size" />
              </div>
            </div>


            <div class="flex gap-1 mr-2 align-items-center">
              <div class="flex align-items-center gap-1 mr-2 border-right-1 border-white-alpha-10 pr-2" v-if="store.lastFolderPath">
                  <Button class="p-button-sm nav-btn"
                          :class="{ 'active-nav-btn': store.recursiveView }"
                          v-tooltip.bottom="'Include Subfolders'"
                          @click="toggleRecursive">
                    <template #icon><Network :size="20" /></template>
                  </Button>
                  <Button class="p-button-sm nav-btn"
                          :class="{ 'active-nav-btn': store.autoShowLatest }"
                          v-tooltip.bottom="'Auto-Show Latest Image'"
                          @click="store.toggleAutoShowLatest()">
                    <template #icon><Zap :size="20" /></template>
                  </Button>
              </div>

              <Button class="p-button-sm nav-btn"
                      :class="{ 'active-nav-btn': store.viewMode === 'gallery' }"
                      @click="store.setViewMode('gallery')"
                      v-tooltip.bottom="'Gallery View'">
                <template #icon><LayoutGrid :size="20" /></template>
              </Button>
              <Button class="p-button-sm nav-btn"
                      :class="{ 'active-nav-btn': store.viewMode === 'browser' }"
                      @click="store.setViewMode('browser')"
                      v-tooltip.bottom="'Browser View'">
                <template #icon><Image :size="20" /></template>
              </Button>
            </div>

            <div class="flex align-items-center gap-2 mr-2">
              <Chip v-if="store.activeCollection"
                    :label="store.activeCollection"
                    removable @remove="clearCollection"
                    class="collection-chip text-xs">
                <template #icon><Folder :size="12" /></template>
              </Chip>

              <span class="search-field">
                  <Search :size="14" class="search-icon" />
                  <InputText v-model="store.searchQuery" placeholder="Search..." class="p-inputtext-sm w-15rem glass-input"
                             @keyup.enter="onSearch"/>
                  <X v-if="store.searchQuery" :size="14" class="search-clear" @click="store.clearSearch()" />
              </span>

              <div class="flex align-items-center gap-2 ml-2" v-tooltip.bottom="'Include AI Tags in Search'">
                <InputSwitch v-model="store.includeAiTags" @change="toggleAiTags" class="ai-tags-toggle" aria-labelledby="ai-tags-label" />
                <span id="ai-tags-label" style="cursor: default" class="text-xs font-bold uppercase tracking-wider select-none"
                       :class="store.includeAiTags ? 'text-primary' : 'text-gray-500'">AI Tags</span>
              </div>
            </div>

            <div class="flex gap-2 align-items-center flex-wrap justify-content-center"
                 @pointerdown.capture="usedPointer = true" @keydown.capture="usedPointer = false">

              <!-- Tooltips sit on the wrapper, not the Dropdown: PrimeVue's Tooltip resolves a
                   .p-inputwrapper element to its inner <input>, and a non-editable, non-filter
                   Dropdown renders a <span> label instead, so the directive would target null. -->
              <div class="flex align-items-center" v-tooltip.bottom="'Filter by Model'">
                <Dropdown @hide="releaseFocus" :options="store.availableModels" v-model="store.selectedModel"
                          placeholder="Model" class="p-button-sm"
                          :showClear="isFilterActive(store.selectedModel)"
                          @change="store.setFilter('model', $event.value)"
                          :scrollHeight="'40vh'"
                          @before-show="refreshFilters">
                  <template #clearicon>
                    <X :size="12" class="cursor-pointer" @click.stop="clearFilter('model')" />
                  </template>
                </Dropdown>
              </div>

              <div class="flex align-items-center" v-tooltip.bottom="'Filter by Sampler'">
                <Dropdown @hide="releaseFocus" :options="store.availableSamplers" v-model="store.selectedSampler"
                          placeholder="Sampler" class="p-button-sm"
                          :showClear="isFilterActive(store.selectedSampler)"
                          @change="store.setFilter('sampler', $event.value)"
                          :scrollHeight="'40vh'"
                          @before-show="refreshFilters">
                  <template #clearicon>
                    <X :size="12" class="cursor-pointer" @click.stop="clearFilter('sampler')" />
                  </template>
                </Dropdown>
              </div>

              <div class="flex align-items-center" v-tooltip.bottom="'Filter by LoRA'">
                <Dropdown @hide="releaseFocus" :options="store.availableLoras" v-model="store.selectedLora"
                          placeholder="LoRA" class="p-button-sm"
                          :showClear="isFilterActive(store.selectedLora)"
                          @change="store.setFilter('lora', $event.value)"
                          :scrollHeight="'40vh'"
                          @before-show="refreshFilters">
                  <template #clearicon>
                    <X :size="12" class="cursor-pointer" @click.stop="clearFilter('lora')" />
                  </template>
                </Dropdown>
              </div>

              <div class="flex align-items-center" v-tooltip.bottom="'Filter by Rating'">
                <Dropdown @hide="releaseFocus" v-model="store.selectedRating"
                          :options="['Any Star Count', '1', '2', '3', '4', '5']"
                          placeholder="Stars" class="p-button-sm"
                          :showClear="isFilterActive(store.selectedRating)"
                          @change="store.setFilter('rating', $event.value)"
                          :scrollHeight="'40vh'">
                  <template #clearicon>
                    <X :size="12" class="cursor-pointer" @click.stop="clearFilter('rating')" />
                  </template>
                  <template #option="slotProps">
                    <div v-if="slotProps.option === 'Any Star Count'" class="flex align-items-center">
                      <span>Any Star Count</span>
                    </div>
                    <div v-else class="flex">
                      <Star v-for="i in 5" :key="i" :size="14" class="mr-1"
                            :class="i <= parseInt(slotProps.option) ? 'text-yellow-500' : 'text-500'"
                            :fill="i <= parseInt(slotProps.option) ? 'currentColor' : 'none'" />
                    </div>
                  </template>
                  <template #value="slotProps">
                    <div v-if="slotProps.value === 'Any Star Count'" class="flex align-items-center">
                      <span>Starred</span>
                    </div>
                    <div v-else-if="slotProps.value" class="flex align-items-center gap-1">
                      <span>{{ slotProps.value }}</span>
                      <Star :size="12" fill="currentColor" class="text-yellow-500" />
                    </div>
                    <span v-else>
                      {{ slotProps.placeholder }}
                    </span>
                  </template>
                </Dropdown>
              </div>

              <div class="flex align-items-center flex-shrink-0" v-tooltip.bottom="'Sort order'">
                <Dropdown @hide="releaseFocus" :model-value="store.sortOrder" :options="sortOptions"
                          option-label="label" option-value="value" class="p-button-sm"
                          aria-label="Sort order"
                          @change="store.setSort($event.value)"/>
              </div>
            </div>
          </div>
      </div>
    </template>

    <template #end>
      <div class="flex gap-3 align-items-center">
        <!-- Indexing Status Indicator -->
        <div v-if="store.isIndexing" class="flex align-items-center gap-2 text-xs text-primary animate-pulse">
            <Loader2 :size="14" class="icon-spin" />
            <span>Indexing: {{ store.filesProcessed }} / {{ store.totalFilesToScan }}</span>
        </div>
        <div v-else-if="store.totalFilesToScan > 0" class="flex align-items-center gap-2 text-xs text-green-400">
            <CheckCircle2 :size="14" />
            <span>Indexed: {{ store.totalFilesToScan }} files</span>
        </div>

        <Button :class="[ store.isSidebarOpen ? 'text-primary' : 'text-secondary' ]"
                class="p-button-rounded p-button-text"
                @click="toggleSidebar"
                v-tooltip.bottom="'Toggle Metadata'"
                v-if="store.viewMode === 'browser'">
          <template #icon><Info :size="20" /></template>
        </Button>
      </div>
    </template>
  </Toolbar>
</template>

<style scoped>
.browser-toolbar-glass {
  background: var(--color-surface-1, #14151B);
  border-radius: 0;
  border-bottom: var(--border-width, 1px) solid var(--color-border-subtle, rgba(255, 255, 255, 0.06));
  box-shadow: var(--shadow-card, 0 1px 2px rgba(0,0,0,0.4));
  position: relative;
  z-index: 10;
}

.glass-input {
  background: var(--color-surface-1, #14151B) !important;
  border: var(--border-width, 1px) solid var(--color-border-default, rgba(255, 255, 255, 0.10)) !important;
  color: var(--color-text-primary, #F2F3F7) !important;
}

.glass-input:enabled:focus {
  border-color: var(--color-border-focus, #4FD8D0) !important;
  box-shadow: var(--glow-primary, 0 0 0 3px rgba(79, 216, 208, 0.16)) !important;
}

/* PrimeVue's input icon classes only place its own <i> icons, not Lucide's <svg>. */
.search-field {
  position: relative;
  display: inline-flex;
  align-items: center;
}

.search-field input {
  padding-left: var(--space-8, 32px) !important;
  padding-right: var(--space-8, 32px) !important;
}

.search-icon,
.search-clear {
  position: absolute;
  color: var(--color-text-secondary, #9294A3);
}

.search-icon {
  left: var(--space-2-5, 10px);
  pointer-events: none;
}

.search-clear {
  right: var(--space-2-5, 10px);
  cursor: pointer;
}

.collection-chip {
  background: var(--color-accent-primary-bg, rgba(79, 216, 208, 0.12)) !important;
  color: var(--color-accent-primary, #4FD8D0) !important;
  border: var(--border-width, 1px) solid rgba(79, 216, 208, 0.25) !important;
}

:deep(.p-toolbar) {
  background: transparent !important;
  border: none !important;
}

/* AI Tags Toggle Specific Overrides */
:deep(.ai-tags-toggle.p-inputswitch) {
    width: 2.4rem !important;
    height: 1.2rem !important;
}

:deep(.ai-tags-toggle.p-inputswitch .p-inputswitch-slider) {
    background-color: var(--color-surface-2, #23252F) !important;
    border: var(--border-width, 1px) solid var(--color-border-default, rgba(255, 255, 255, 0.10)) !important;
}

:deep(.ai-tags-toggle.p-inputswitch.p-inputswitch-checked .p-inputswitch-slider) {
    background-color: var(--color-accent-primary, #4FD8D0) !important;
    border-color: var(--color-accent-primary, #4FD8D0) !important;
}

:deep(.ai-tags-toggle.p-inputswitch .p-inputswitch-slider:before) {
    background-color: var(--color-text-secondary, #9294A3) !important;
    width: 0.8rem !important;
    height: 0.8rem !important;
    left: 0.2rem !important;
    margin-top: -0.4rem !important;
}

:deep(.ai-tags-toggle.p-inputswitch.p-inputswitch-checked .p-inputswitch-slider:before) {
    background-color: var(--color-text-on-accent, #06101A) !important;
    transform: translateX(1.2rem) !important;
}

.text-primary {
    color: var(--color-accent-primary, #4FD8D0) !important;
}

@keyframes pulse {
    0% { opacity: 1; }
    50% { opacity: 0.7; }
    100% { opacity: 1; }
}

.animate-pulse {
    animation: pulse 2s cubic-bezier(0.4, 0, 0.6, 1) infinite;
}

.icon-spin {
    animation: spin 1s linear infinite;
}

@keyframes spin {
    from { transform: rotate(0deg); }
    to { transform: rotate(360deg); }
}
</style>

