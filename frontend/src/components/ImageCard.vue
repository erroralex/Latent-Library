<script setup>
/**
 * @file ImageCard.vue
 * @description A compact, high-performance UI component for displaying image thumbnails within a grid or list.
 *
 * This component is optimized for use within virtualized containers. It renders an image with a blurred
 * background effect to maintain a consistent aspect ratio regardless of the source image's dimensions.
 * It also features an information overlay that displays key metadata (rating, model name, filename)
 * without requiring additional network requests, as it consumes data passed via the {@code file} prop.
 *
 * Key functionalities:
 * - **Visual Consistency:** Implements a "glass" overlay and blurred background for a premium aesthetic.
 * - **Contextual Interaction:** Emits a custom {@code contextmenu} event to allow parent components to handle right-click actions.
 * - **Lazy Loading:** Utilizes native browser lazy loading for images to optimize initial page load and scroll performance.
 * - **Authenticated Media:** Uses the {@code authenticatedUrl} helper to ensure thumbnails are loaded with the required security token.
 * - **Responsive Metadata:** Conditionally renders star ratings and model information based on availability.
 */
import {computed, ref, watch} from 'vue';
import Card from 'primevue/card';
import {authenticatedUrl} from '@/services/api';
import MissingFileThumb from '@/components/ds/MissingFileThumb.vue';
import {Star} from 'lucide-vue-next';

const props = defineProps({
  file: {
    type: Object,
    required: true
  }
});

const imageUrl = computed(() => authenticatedUrl(`/api/images/thumbnail?path=${encodeURIComponent(props.file.path)}`));

/**
 * The thumbnail endpoint 404s when the source file cannot be read. Cards are recycled by the
 * virtualized grid, so the flag has to reset whenever the card is bound to a different file -
 * otherwise one missing file would poison every row that later reuses its DOM node.
 */
const isMissing = ref(false);
watch(() => props.file.path, () => {
  isMissing.value = false;
});

const emit = defineEmits(['contextmenu']);

const onRightClick = (event) => {
  emit('contextmenu', {event, file: props.file});
};

</script>

<template>
  <div @contextmenu.prevent="onRightClick" class="h-full">
    <Card
        class="h-full cursor-pointer hover:surface-hover transition-colors transition-duration-150 overflow-hidden relative border-none">
      <template #header>
        <div class="aspect-ratio-container surface-card flex align-items-center justify-content-center relative h-full">

          <template v-if="!isMissing">
            <img :src="imageUrl" alt="" aria-hidden="true" loading="lazy" decoding="async"
                 class="absolute top-0 left-0 w-full h-full opacity-50"
                 style="object-fit: cover; filter: blur(10px); pointer-events: none;" />

            <img :src="imageUrl" alt="" loading="lazy" decoding="async"
                 class="lazy-image relative w-full h-full"
                 style="object-fit: contain; z-index: 1;"
                 @error="isMissing = true" />
          </template>

          <MissingFileThumb v-else class="absolute top-0 left-0" />

          <div class="absolute bottom-0 left-0 w-full p-2 glass-overlay flex flex-column gap-1" style="z-index: 2;">
            <div class="flex gap-1" v-if="file.rating > 0">
              <Star v-for="i in 5" :key="i" :size="11"
                    :class="i <= file.rating ? 'text-yellow-500' : 'text-white-alpha-30'"
                    :fill="i <= file.rating ? 'currentColor' : 'none'" />
            </div>

            <div v-if="file.model"
                 class="text-xs text-white-alpha-80 text-overflow-ellipsis white-space-nowrap overflow-hidden font-semibold">
              {{ file.model }}
            </div>

            <div class="text-xs text-white text-overflow-ellipsis white-space-nowrap overflow-hidden"
                 :title="file.path">
              {{ file.path.split(/[\\/]/).pop() }}
            </div>
          </div>
        </div>
      </template>
      <template #content>
      </template>
    </Card>
  </div>
</template>

<style scoped>
.aspect-ratio-container {
  aspect-ratio: 1 / 1;
  overflow: hidden;
  background-color: var(--color-surface-1, #14151B);
  border: var(--border-width, 1px) solid var(--color-border-subtle, rgba(255, 255, 255, 0.06));
  border-radius: var(--radius-md, 8px);
  transition: border-color var(--duration-base, 180ms) var(--ease-standard, cubic-bezier(0.4,0,0.2,1)),
              box-shadow var(--duration-base, 180ms) var(--ease-standard, cubic-bezier(0.4,0,0.2,1));
}

.aspect-ratio-container:hover {
  border-color: var(--color-border-strong, rgba(255, 255, 255, 0.18));
  box-shadow: var(--glow-primary, 0 0 0 3px rgba(79, 216, 208, 0.16));
}

.glass-overlay {
  background: var(--color-surface-overlay, rgba(10, 10, 13, 0.72));
  backdrop-filter: var(--blur-glass, blur(20px));
  -webkit-backdrop-filter: var(--blur-glass, blur(20px));
  border-top: var(--border-width, 1px) solid var(--color-border-subtle, rgba(255, 255, 255, 0.06));
}

.text-yellow-500 {
  color: var(--color-warning, #F5B84E) !important;
}

:deep(.p-card-body) {
  padding: 0;
  height: 100%;
}

:deep(.p-card-content) {
  padding: 0;
}

:deep(.p-card) {
  background: transparent;
  box-shadow: none;
}
</style>