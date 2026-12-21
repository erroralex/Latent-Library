<script setup>
/**
 * @file CustomContextSubMenu.vue
 * @description A recursive submenu component for the CustomContextMenu aligned with the Latent Design System.
 */
import { ref, nextTick } from 'vue';
import { submenuPlacement } from '@/composables/menuPosition';
import { ChevronRight } from 'lucide-vue-next';

const props = defineProps({
  model: {
    type: Array,
    default: () => []
  }
});

const emit = defineEmits(['execute', 'close']);
const activeSubmenu = ref(null);

const placement = ref({toLeft: false, up: 0});

const onMouseEnter = async (index, event) => {
  const item = event.currentTarget;
  placement.value = {toLeft: false, up: 0};
  activeSubmenu.value = index;
  await nextTick();
  const submenu = item.querySelector('.submenu-wrapper');
  if (submenu) {
    placement.value = submenuPlacement(submenu.getBoundingClientRect(),
        {width: window.innerWidth, height: window.innerHeight});
  }
};

const onMouseLeave = () => {
  activeSubmenu.value = null;
};

const execute = (item) => {
  if (!item.disabled) {
    if (item.command) {
      item.command();
    }
    emit('execute');
  }
};
</script>

<template>
  <ul class="custom-menu-list">
    <template v-for="(item, index) in model" :key="index">
      <li v-if="item.separator" class="menu-separator"></li>

      <li
        v-else-if="item.visible !== false"
        class="menu-item"
        :class="{ 'disabled': item.disabled, 'has-submenu': item.items }"
        @click.stop="execute(item)"
        @mouseenter="onMouseEnter(index, $event)"
        @mouseleave="onMouseLeave"
      >
        <div class="menu-item-content">
          <component v-if="item.icon" :is="item.icon" :size="14"
                      :fill="item.iconFilled ? 'currentColor' : 'none'" class="menu-icon" />
          <span class="menu-label">{{ item.label }}</span>
          <ChevronRight v-if="item.items" :size="12" class="submenu-arrow" />
        </div>

        <div v-if="item.items && activeSubmenu === index" class="submenu-wrapper"
             :class="{ 'to-left': placement.toLeft }" :style="{ marginTop: -placement.up + 'px' }">
          <div class="custom-context-menu submenu">
            <CustomContextSubMenu :model="item.items" @execute="emit('execute')" />
          </div>
        </div>
      </li>
    </template>
  </ul>
</template>

<style scoped>
.custom-menu-list {
  list-style: none;
  padding: 0;
  margin: 0;
}

.menu-separator {
  height: 1px;
  background: var(--color-border-subtle, rgba(255, 255, 255, 0.06));
  margin: var(--space-1, 4px) 0;
}

.menu-item {
  padding: var(--space-2, 8px) var(--space-3, 12px);
  border-radius: var(--radius-sm, 6px);
  color: var(--color-text-primary, #F2F3F7);
  font-family: var(--font-sans, Inter, sans-serif);
  font-size: var(--text-body-sm, 13px);
  cursor: pointer;
  transition: all var(--duration-fast, 120ms) var(--ease-standard, cubic-bezier(0.4,0,0.2,1));
  display: flex;
  align-items: center;
  position: relative;
}

.menu-item:hover {
  background: var(--color-surface-2, #23252F);
  color: var(--color-accent-primary, #67E0D8);
}

.menu-item.disabled {
  opacity: 0.4;
  cursor: default;
  pointer-events: none;
}

.menu-item-content {
  display: flex;
  align-items: center;
  width: 100%;
}

.menu-icon {
  margin-right: var(--space-2-5, 10px);
  color: var(--color-text-primary, #F2F3F7);
  width: 16px;
  flex-shrink: 0;
  transition: color var(--duration-fast, 120ms) var(--ease-standard, cubic-bezier(0.4,0,0.2,1));
}

.menu-label {
  flex-grow: 1;
  font-weight: 500;
  color: var(--color-text-primary, #F2F3F7);
  transition: color var(--duration-fast, 120ms) var(--ease-standard, cubic-bezier(0.4,0,0.2,1));
}

.submenu-arrow {
  font-size: var(--text-label, 12px);
  margin-left: var(--space-2-5, 10px);
  color: var(--color-text-secondary, #9294A3);
  transition: color var(--duration-fast, 120ms) var(--ease-standard, cubic-bezier(0.4,0,0.2,1));
}

.menu-item:hover > .menu-item-content > .menu-icon,
.menu-item:hover > .menu-item-content > .menu-label,
.menu-item:hover > .menu-item-content > .submenu-arrow {
  color: var(--color-accent-primary, #67E0D8) !important;
}

.submenu-wrapper {
  position: absolute;
  top: -4px;
  left: 100%;
  padding-left: var(--space-1, 4px);
  z-index: 1000;
  color: var(--color-text-primary, #F2F3F7);
}

/* The menu class is fixed to the screen; a submenu has to give its wrapper a size. */
.submenu-wrapper > .submenu {
  position: static;
  white-space: nowrap;
}

.submenu-wrapper.to-left {
  left: auto;
  right: 100%;
  padding-left: 0;
  padding-right: var(--space-1, 4px);
}

</style>
