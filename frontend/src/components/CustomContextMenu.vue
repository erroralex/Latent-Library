<script setup>
/**
 * @file CustomContextMenu.vue
 * @description A highly customizable, programmatic context menu component.
 *
 * This component is designed to be triggered manually from parent components. It uses Vue's Teleport
 * feature to render the menu at the body level, ensuring it bypasses any parent container clipping
 * or z-index issues.
 *
 * Key functionalities:
 * - Programmatic Control: Exposed `show` and `hide` methods allow precise control over menu visibility and positioning.
 * - Dynamic Positioning: Opens at the mouse pointer, or before it where it would leave the screen.
 * - Auto-closing: Implements global listeners to close the menu on clicks, scrolls, or subsequent context menu actions.
 * - Flexible Schema: Supports labels, icons, separators, and conditional visibility for menu items.
 */
import {ref, nextTick, onBeforeUnmount} from 'vue';
import {menuPosition} from '@/composables/menuPosition';
import CustomContextSubMenu from './CustomContextSubMenu.vue';

const props = defineProps({
  model: {
    type: Array,
    default: () => []
  }
});

const visible = ref(false);
const x = ref(0);
const y = ref(0);
const menuRef = ref(null);

const show = async (event) => {
  if (!event) {
    console.error("CustomContextMenu: No event passed to show()");
    return;
  }

  event.preventDefault();
  event.stopPropagation();

  x.value = event.clientX;
  y.value = event.clientY;
  visible.value = true;

  // Its size is known only once it is rendered, which is still before it is painted.
  const pointer = {x: event.clientX, y: event.clientY};
  await nextTick();
  const menu = menuRef.value;
  if (!menu) return;
  const at = menuPosition(pointer, {width: menu.offsetWidth, height: menu.offsetHeight},
      {width: window.innerWidth, height: window.innerHeight});
  x.value = at.x;
  y.value = at.y;

  setTimeout(() => {
    window.addEventListener('click', closeMenu);
    window.addEventListener('contextmenu', closeMenu);
    window.addEventListener('scroll', hide, {capture: true});
  }, 50);
};

const hide = () => {
  visible.value = false;
  window.removeEventListener('click', closeMenu);
  window.removeEventListener('contextmenu', closeMenu);
  window.removeEventListener('scroll', hide, {capture: true});
};

const closeMenu = () => {
  hide();
};

onBeforeUnmount(() => {
  hide();
});

defineExpose({show, hide});
</script>

<template>
  <Teleport to="body">
    <div
        v-if="visible"
        ref="menuRef"
        class="custom-context-menu"
        :style="{ top: y + 'px', left: x + 'px' }"
        @contextmenu.prevent
    >
      <CustomContextSubMenu :model="model" @execute="hide" />
    </div>
  </Teleport>
</template>

<style>
.custom-context-menu {
  position: fixed;
  z-index: 999999 !important;
  min-width: 200px;
  background: var(--color-surface-1, #14151B);
  border: var(--border-width, 1px) solid var(--color-border-default, rgba(255, 255, 255, 0.10));
  border-radius: var(--radius-md, 8px);
  box-shadow: var(--shadow-panel, 0 20px 60px -20px rgba(0,0,0,0.65));
  padding: var(--space-1, 4px);
  color: var(--color-text-primary, #F2F3F7);
  font-family: var(--font-sans, Inter, sans-serif);
  font-size: var(--text-body-sm, 13px);
  overflow: visible;
  user-select: none;
}

</style>