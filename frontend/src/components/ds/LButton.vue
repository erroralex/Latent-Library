<script setup>
const props = defineProps({
  variant: {
    type: String,
    default: 'secondary', // 'primary' | 'secondary' | 'ghost' | 'danger' | 'cta'
    validator: (v) => ['primary', 'secondary', 'ghost', 'danger', 'cta'].includes(v)
  },
  size: {
    type: String,
    default: 'md', // 'sm' | 'md' | 'lg'
    validator: (v) => ['sm', 'md', 'lg'].includes(v)
  },
  disabled: {
    type: Boolean,
    default: false
  }
});

const emit = defineEmits(['click']);

const handleClick = (e) => {
  if (!props.disabled) emit('click', e);
};
</script>

<template>
  <button type="button"
    class="l-button"
    :class="[variant, size, { disabled }]"
    :disabled="disabled"
    @click="handleClick"
  >
    <slot name="icon" />
    <slot name="icon-left" />
    <slot />
    <slot name="icon-right" />
  </button>
</template>

<style scoped>
.l-button {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: var(--space-2, 8px);
  border-radius: var(--radius-md, 8px);
  font-family: var(--font-sans, Inter, sans-serif);
  font-weight: 600;
  cursor: pointer;
  user-select: none;
  white-space: nowrap;
  transition: background var(--duration-base, 180ms) var(--ease-standard, cubic-bezier(0.4,0,0.2,1)),
              border-color var(--duration-base, 180ms) var(--ease-standard, cubic-bezier(0.4,0,0.2,1)),
              box-shadow var(--duration-base, 180ms) var(--ease-standard, cubic-bezier(0.4,0,0.2,1)),
              opacity var(--duration-base, 180ms) var(--ease-standard, cubic-bezier(0.4,0,0.2,1));
  outline: none;
}

/* Sizes */
.l-button.sm {
  height: 30px;
  padding: 0 var(--space-2-5, 10px);
  font-size: var(--text-label, 12px);
}
.l-button.md {
  height: 36px;
  padding: 0 var(--space-3-5, 14px);
  font-size: var(--text-body-sm, 13px);
}
.l-button.lg {
  height: 42px;
  padding: 0 18px;
  font-size: var(--text-body, 14px);
}

/* Variants */
.l-button.primary {
  background: var(--color-surface-3, #262835);
  color: var(--color-text-primary, #F2F3F7);
  border: var(--border-width, 1px) solid var(--color-border-strong, rgba(255, 255, 255, 0.18));
}
.l-button.primary:hover:not(:disabled) {
  border-color: var(--color-accent-primary, #4FD8D0);
  box-shadow: var(--glow-primary, 0 0 0 3px rgba(79, 216, 208, 0.16));
}

.l-button.secondary {
  background: var(--color-surface-1, #14151B);
  color: var(--color-text-primary, #F2F3F7);
  border: var(--border-width, 1px) solid var(--color-border-default, rgba(255, 255, 255, 0.10));
  box-shadow: var(--shadow-card, 0 1px 2px rgba(0,0,0,0.4));
}
.l-button.secondary:hover:not(:disabled) {
  border-color: var(--color-border-strong, rgba(255, 255, 255, 0.18));
  box-shadow: var(--glow-primary, 0 0 0 3px rgba(79, 216, 208, 0.16));
}

.l-button.ghost {
  background: transparent;
  color: var(--color-text-secondary, #9294A3);
  border: var(--border-width, 1px) solid transparent;
}
.l-button.ghost:hover:not(:disabled) {
  background: var(--color-surface-2, #23252F);
  color: var(--color-text-primary, #F2F3F7);
}

.l-button.danger {
  background: var(--color-danger-bg, rgba(242, 102, 91, 0.12));
  color: var(--color-danger, #F2665B);
  border: var(--border-width, 1px) solid rgba(242, 102, 91, 0.25);
}
.l-button.danger:hover:not(:disabled) {
  background: rgba(242, 102, 91, 0.22);
  box-shadow: var(--glow-danger, 0 0 0 3px rgba(242, 102, 91, 0.16));
}

.l-button.cta {
  background: var(--gradient-brand, linear-gradient(135deg, #4FD8D0 0%, #9B7EF5 100%));
  color: var(--color-text-on-accent, #06101A);
  border: var(--border-width, 1px) solid transparent;
}
.l-button.cta:hover:not(:disabled) {
  box-shadow: var(--glow-primary, 0 0 0 3px rgba(79, 216, 208, 0.16));
  opacity: 0.95;
}

.l-button:focus-visible {
  border-color: var(--color-border-focus, #4FD8D0);
  box-shadow: var(--glow-primary, 0 0 0 3px rgba(79, 216, 208, 0.16));
}

.l-button:disabled,
.l-button.disabled {
  opacity: 0.45;
  cursor: not-allowed;
  box-shadow: none !important;
}
</style>
