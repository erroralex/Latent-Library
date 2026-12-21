<script setup>
/**
 * @file SettingsModal.vue
 * @description Settings modal dialog for Latent Library aligned with the Latent Design System.
 */
import { ref } from 'vue';
import { Settings, Palette, SlidersHorizontal, Database, FolderOpen, RefreshCw, Tag, Trash2, Heart } from 'lucide-vue-next';

const props = defineProps({
  visible: { type: Boolean, required: true },
  isRecursive: { type: Boolean, default: false },
  autoShowLatest: { type: Boolean, default: false }
});

const emit = defineEmits(['update:visible', 'update:isRecursive', 'update:autoShowLatest', 'clearDb', 'reindex', 'clearModels', 'clearTags', 'clearUnorganized', 'clearThumbnails', 'openDataFolder']);

const appVersion = ref('1.4.0');

const openKofi = () => {
  const url = 'https://ko-fi.com/error_alex';
  if (window.electronAPI) {
    window.electronAPI.openExternal(url);
  } else {
    window.open(url, '_blank', 'noopener,noreferrer');
  }
};

const wipeDatabase = () => {
  const question = 'Wipe the database? All ratings, tags, notes, collections and pinned folders '
      + 'are removed. Your image files are not touched.';
  if (window.confirm(question)) emit('clearDb');
};

const close = () => {
  emit('update:visible', false);
};
</script>

<template>
  <Teleport to="body">
  <div v-if="visible" class="modal-scrim-ds" @click.self="close">
    <div class="modal-box-ds" role="dialog" aria-modal="true">

      <div class="modal-header-ds">
        <div class="modal-title-group-ds">
          <Settings :size="18" class="modal-header-icon-ds" />
          <h2 class="modal-title-ds">Settings</h2>
        </div>
        <button type="button" class="win-btn-ds" @click="close" title="Close">
          <span>✕</span>
        </button>
      </div>

      <div class="modal-body-ds">

        <!-- Theme Info -->
        <section class="modal-section-ds">
          <h3 class="modal-section-title-ds">
            <Palette :size="12" /> Appearance
          </h3>
          <div class="theme-info-box-ds">
            <div class="swatch-ds"></div>
            <div class="theme-desc-ds">
              <span class="theme-name-ds">Latent Design System</span>
              <span class="theme-sub-ds">Unified Dark Theme (Cyan & Violet)</span>
            </div>
            <span class="badge-ds accent">Active</span>
          </div>
        </section>

        <!-- Default Toggles -->
        <section class="modal-section-ds">
          <h3 class="modal-section-title-ds">
            <SlidersHorizontal :size="12" /> Scanning & Monitoring
          </h3>
          <div class="toggle-list-ds">
            <div class="toggle-row-ds">
              <div class="toggle-info-ds">
                <span class="toggle-name-ds">Deep Scan</span>
                <span class="toggle-desc-ds">Recursively scan all subfolders</span>
              </div>
              <label class="toggle-control-ds">
                <input type="checkbox" :checked="isRecursive"
                       @change="e => emit('update:isRecursive', e.target.checked)" class="sr-only"/>
                <span class="toggle-track-ds" :class="{ checked: isRecursive }"><span class="toggle-thumb-ds"></span></span>
                <span class="sr-only">Deep Scan</span>
              </label>
            </div>
            <div class="toggle-row-ds">
              <div class="toggle-info-ds">
                <span class="toggle-name-ds">Auto-Show Latest</span>
                <span class="toggle-desc-ds">Automatically focus newly generated images</span>
              </div>
              <label class="toggle-control-ds">
                <input type="checkbox" :checked="autoShowLatest"
                       @change="e => emit('update:autoShowLatest', e.target.checked)" class="sr-only"/>
                <span class="toggle-track-ds" :class="{ checked: autoShowLatest }"><span class="toggle-thumb-ds"></span></span>
                <span class="sr-only">Auto-Show Latest</span>
              </label>
            </div>
          </div>
        </section>

        <!-- Data Management -->
        <section class="modal-section-ds">
          <h3 class="modal-section-title-ds">
            <Database :size="12" /> Data Management
          </h3>
          <div class="action-buttons-grid-ds">
            <button type="button" class="action-btn-ds" @click="emit('openDataFolder')">
              <FolderOpen :size="14" /> Open Data Folder
            </button>
            <button type="button" class="action-btn-ds warning" @click="emit('reindex')">
              <RefreshCw :size="14" /> Re-index All
            </button>
            <button type="button" class="action-btn-ds danger" @click="emit('clearTags')">
              <Tag :size="14" /> Clear AI Tags
            </button>
            <button type="button" class="action-btn-ds danger" @click="wipeDatabase">
              <Trash2 :size="14" /> Wipe Database
            </button>
          </div>
        </section>

        <!-- Support Section -->
        <section class="modal-section-ds">
          <h3 class="modal-section-title-ds">
            <Heart :size="12" /> Support
          </h3>
          <button type="button" class="kofi-btn-ds" @click="openKofi">
            <svg width="18" height="18" viewBox="0 0 24 24" fill="currentColor">
              <path
                  d="M23.881 8.948c-.773-4.085-4.859-4.593-4.859-4.593H.723c-.604 0-.679.798-.679.798s-.082 7.324-.022 11.822c.164 2.424 2.586 2.672 2.586 2.672s8.267-.023 11.966-.049c2.438-.426 2.683-2.566 2.658-3.734 4.352.24 7.422-2.831 6.649-6.916zm-11.062 3.511c-1.246 1.453-4.011 3.976-4.011 3.976s-.121.119-.31.023c-.076-.057-.108-.09-.108-.09-.443-.441-3.368-3.049-4.034-3.954-.709-.965-1.041-2.7-.091-3.71.951-1.01 3.005-1.086 4.363.407 0 0 1.565-1.782 3.468-.963 1.904.82 1.832 3.011.723 4.311zm6.173.478c-.928.116-1.682.028-1.682.028V7.284h1.77s1.971.551 1.971 2.638c0 1.913-.985 2.667-2.059 3.015z"/>
            </svg>
            Support on Ko-fi
          </button>
        </section>

        <section class="modal-section-ds version-section-ds">
          <span class="version-text-ds">Latent Library v{{ appVersion }}</span>
        </section>

      </div>
    </div>
  </div>
  </Teleport>
</template>

<style scoped>
.modal-scrim-ds {
  position: fixed;
  inset: 0;
  z-index: 2000;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: var(--space-5, 20px);
  background: var(--color-surface-overlay, rgba(10, 10, 13, 0.72));
  backdrop-filter: var(--blur-glass, blur(20px));
}

.modal-box-ds {
  width: 100%;
  max-width: 440px;
  background: var(--color-surface-1, #14151B);
  border: var(--border-width, 1px) solid var(--color-border-strong, rgba(255, 255, 255, 0.18));
  border-radius: var(--radius-xl, 16px);
  box-shadow: var(--shadow-panel, 0 20px 60px -20px rgba(0,0,0,0.65));
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.modal-header-ds {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: var(--space-4, 16px) var(--space-5, 20px);
  border-bottom: var(--border-width, 1px) solid var(--color-border-subtle, rgba(255, 255, 255, 0.06));
  background: var(--color-surface-2, #23252F);
}

.modal-title-group-ds {
  display: flex;
  align-items: center;
  gap: var(--space-2-5, 10px);
}

.modal-header-icon-ds {
  color: var(--color-accent-primary, #4FD8D0);
  font-size: 1.1rem;
}

.modal-title-ds {
  margin: 0;
  font-size: var(--text-body-lg, 16px);
  font-weight: 700;
  color: var(--color-text-primary, #F2F3F7);
  font-family: var(--font-sans, Inter, sans-serif);
}

.modal-body-ds {
  padding: 0;
  max-height: 75vh;
  overflow-y: auto;
}

.modal-section-ds {
  padding: var(--space-4, 16px) var(--space-5, 20px);
  border-bottom: var(--border-width, 1px) solid var(--color-border-subtle, rgba(255, 255, 255, 0.06));
}

.modal-section-title-ds {
  display: flex;
  align-items: center;
  gap: var(--space-2, 8px);
  margin: 0 0 var(--space-3, 12px);
  font-size: var(--text-caption, 11px);
  font-weight: 700;
  text-transform: uppercase;
  letter-spacing: 0.05em;
  color: var(--color-text-secondary, #9294A3);
  font-family: var(--font-sans, Inter, sans-serif);
}

.theme-info-box-ds {
  display: flex;
  align-items: center;
  gap: var(--space-3, 12px);
  padding: var(--space-3, 12px);
  background: var(--color-surface-2, #23252F);
  border: var(--border-width, 1px) solid var(--color-border-subtle, rgba(255, 255, 255, 0.06));
  border-radius: var(--radius-md, 8px);
}

.swatch-ds {
  width: 16px;
  height: 16px;
  border-radius: 50%;
  background: var(--gradient-brand, linear-gradient(135deg, #4FD8D0 0%, #9B7EF5 100%));
}

.theme-desc-ds {
  flex: 1;
  display: flex;
  flex-direction: column;
}

.theme-name-ds {
  font-size: var(--text-body-sm, 13px);
  font-weight: 600;
  color: var(--color-text-primary, #F2F3F7);
}

.theme-sub-ds {
  font-size: var(--text-caption, 11px);
  color: var(--color-text-tertiary, #6F7180);
}

.toggle-list-ds {
  display: flex;
  flex-direction: column;
  gap: var(--space-2-5, 10px);
}

.toggle-row-ds {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.toggle-info-ds {
  display: flex;
  flex-direction: column;
}

.toggle-name-ds {
  font-size: var(--text-body-sm, 13px);
  font-weight: 600;
  color: var(--color-text-primary, #F2F3F7);
}

.toggle-desc-ds {
  font-size: var(--text-caption, 11px);
  color: var(--color-text-tertiary, #6F7180);
}

.toggle-control-ds {
  display: flex;
  align-items: center;
  cursor: pointer;
}

.toggle-track-ds {
  position: relative;
  width: 36px;
  height: 20px;
  border-radius: var(--radius-full, 999px);
  background: var(--color-surface-2, #23252F);
  border: var(--border-width, 1px) solid var(--color-border-default, rgba(255, 255, 255, 0.10));
  transition: background var(--duration-fast, 120ms), border-color var(--duration-fast, 120ms);
}

.toggle-track-ds.checked {
  background: var(--color-accent-primary, #4FD8D0);
  border-color: var(--color-accent-primary, #4FD8D0);
}

.toggle-thumb-ds {
  position: absolute;
  top: 2px;
  left: 2px;
  width: 14px;
  height: 14px;
  border-radius: 50%;
  background: var(--color-text-secondary, #9294A3);
  transition: transform var(--duration-fast, 120ms) var(--ease-standard, cubic-bezier(0.4,0,0.2,1)), background var(--duration-fast, 120ms);
}

.toggle-track-ds.checked .toggle-thumb-ds {
  transform: translateX(16px);
  background: var(--color-text-on-accent, #06101A);
}

.action-buttons-grid-ds {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: var(--space-2, 8px);
}

.action-btn-ds {
  display: flex;
  align-items: center;
  gap: var(--space-1-5, 6px);
  padding: var(--space-2, 8px) var(--space-2-5, 10px);
  border-radius: var(--radius-md, 8px);
  font-size: var(--text-label, 12px);
  font-weight: 600;
  cursor: pointer;
  background: var(--color-surface-2, #23252F);
  color: var(--color-text-primary, #F2F3F7);
  border: var(--border-width, 1px) solid var(--color-border-subtle, rgba(255, 255, 255, 0.06));
  transition: all var(--duration-fast, 120ms) var(--ease-standard, cubic-bezier(0.4,0,0.2,1));
}

.action-btn-ds:hover {
  border-color: var(--color-border-strong, rgba(255, 255, 255, 0.18));
  background: var(--color-surface-3, #262835);
}

.action-btn-ds.warning:hover {
  border-color: var(--color-warning, #F5B84E);
  color: var(--color-warning, #F5B84E);
}

.action-btn-ds.danger:hover {
  border-color: var(--color-danger, #F2665B);
  color: var(--color-danger, #F2665B);
}

.kofi-btn-ds {
  display: inline-flex;
  align-items: center;
  gap: var(--space-2, 8px);
  padding: var(--space-2-5, 10px) var(--space-4, 16px);
  border-radius: var(--radius-md, 8px);
  font-size: var(--text-body-sm, 13px);
  font-weight: 700;
  cursor: pointer;
  background: var(--color-kofi, #FF5E5B);
  color: var(--color-text-on-kofi, #fff);
  border: none;
  transition: opacity var(--duration-fast, 120ms);
}

.kofi-btn-ds:hover {
  opacity: 0.9;
}

.badge-ds.accent {
  background: var(--color-accent-primary-bg, rgba(79, 216, 208, 0.12));
  color: var(--color-accent-primary, #4FD8D0);
  border: var(--border-width, 1px) solid rgba(79, 216, 208, 0.25);
  font-size: var(--text-caption, 11px);
  padding: var(--space-0-5, 2px) var(--space-2, 8px);
  border-radius: var(--radius-full, 999px);
}

.win-btn-ds {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  border-radius: var(--radius-sm, 6px);
  border: var(--border-width, 1px) solid transparent;
  background: transparent;
  color: var(--color-text-tertiary, #6F7180);
  font-size: var(--text-body-sm, 13px);
  cursor: pointer;
}

.win-btn-ds:hover {
  background: var(--color-surface-3, #262835);
  color: var(--color-text-primary, #F2F3F7);
}

.version-section-ds {
  border-bottom: none;
  text-align: center;
}

.version-text-ds {
  font-size: var(--text-caption, 11px);
  color: var(--color-text-tertiary, #6F7180);
  font-family: var(--font-mono, "JetBrains Mono", monospace);
}

.sr-only {
  position: absolute;
  width: 1px;
  height: 1px;
  opacity: 0;
  pointer-events: none;
}
</style>
