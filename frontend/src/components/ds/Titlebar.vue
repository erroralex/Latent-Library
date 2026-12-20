<script setup>
import { ref, onMounted } from 'vue';
import StatusPill from './StatusPill.vue';
import latentMark from '@/assets/latent-mark.svg';
import api from '@/services/api';

const props = defineProps({
  title: {
    type: String,
    default: 'Latent Library'
  }
});

const engineStatus = ref('online');

const checkEngineHealth = async () => {
  try {
    const res = await api.get('/system/version');
    if (res.status === 200) {
      engineStatus.value = 'online';
    } else {
      engineStatus.value = 'starting';
    }
  } catch {
    engineStatus.value = 'offline';
  }
};


onMounted(() => {
  checkEngineHealth();
  setInterval(checkEngineHealth, 10000);
});

const minimize = () => {
  if (window.windowAPI?.minimize) window.windowAPI.minimize();
  else if (window.electronAPI?.minimizeWindow) window.electronAPI.minimizeWindow();
};

const maximize = () => {
  if (window.windowAPI?.maximize) window.windowAPI.maximize();
  else if (window.electronAPI?.maximizeWindow) window.electronAPI.maximizeWindow();
};

const close = () => {
  if (window.windowAPI?.close) window.windowAPI.close();
  else if (window.electronAPI?.closeWindow) window.electronAPI.closeWindow();
};
</script>

<template>
  <header class="latent-titlebar" data-tauri-drag-region="deep">
    <div class="brand-section">
      <img :src="latentMark" alt="Latent Logo" class="brand-icon" />
      <span class="brand-title">{{ title }}</span>
      <StatusPill :status="engineStatus" label="Backend" />

    </div>

    <div class="center-section no-drag">
      <slot />
    </div>

    <div class="window-controls no-drag">
      <button type="button" class="win-btn min" title="Minimize" @click="minimize">
        <svg width="10" height="1" viewBox="0 0 10 1"><rect width="10" height="1" fill="currentColor"/></svg>
      </button>
      <button type="button" class="win-btn max" title="Maximize" @click="maximize">
        <svg width="9" height="9" viewBox="0 0 9 9" fill="none"><rect x="0.5" y="0.5" width="8" height="8" stroke="currentColor"/></svg>
      </button>
      <button type="button" class="win-btn close" title="Close" @click="close">
        <svg width="9" height="9" viewBox="0 0 9 9"><path d="M0.5 0.5L8.5 8.5M8.5 0.5L0.5 8.5" stroke="currentColor" stroke-width="1.2"/></svg>
      </button>
    </div>
  </header>
</template>


<style scoped>
.latent-titlebar {
  height: var(--titlebar-height, 52px);
  min-height: var(--titlebar-height, 52px);
  background: var(--color-bg-canvas, #0A0A0D);
  border-bottom: var(--border-width, 1px) solid var(--color-border-subtle, rgba(255, 255, 255, 0.06));
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 var(--space-4, 16px);
  user-select: none;
  -webkit-app-region: drag;
  z-index: 1000;
}

.brand-section {
  display: flex;
  align-items: center;
  gap: var(--space-2-5, 10px);
}

.brand-icon {
  width: 20px;
  height: 20px;
}

.brand-title {
  font-family: var(--font-sans, Inter, sans-serif);
  font-size: var(--text-body-lg, 16px);
  font-weight: var(--weight-bold, 700);
  background: var(--gradient-brand-text, linear-gradient(90deg,#67E0D8,#AC93F8));
  -webkit-background-clip: text;
  -webkit-text-fill-color: transparent;
  letter-spacing: var(--tracking-tight, -0.01em);
}

.no-drag {
  -webkit-app-region: no-drag;
}

.center-section {
  display: flex;
  align-items: center;
}

.window-controls {
  display: flex;
  align-items: center;
  gap: var(--space-1, 4px);
}

.win-btn {
  width: 28px;
  height: 28px;
  border-radius: var(--radius-sm, 6px);
  border: none;
  background: transparent;
  color: var(--color-text-tertiary, #6F7180);
  display: flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  transition: all var(--duration-fast, 120ms) var(--ease-standard, cubic-bezier(0.4,0,0.2,1));
}

.win-btn:hover {
  background: var(--color-surface-2, #23252F);
  color: var(--color-text-primary, #F2F3F7);
}

.win-btn.min:hover {
  background: var(--color-warning-bg, rgba(245, 184, 78, 0.12));
  color: var(--color-warning, #F5B84E);
}

.win-btn.max:hover {
  background: var(--color-success-bg, rgba(61, 214, 140, 0.12));
  color: var(--color-success, #3DD68C);
}

.win-btn.close:hover {
  background: var(--color-danger, #F2665B);
  color: var(--color-text-on-danger, #FFFFFF);
}
</style>
