/**
 * Mounts a component with what main.js installs: Pinia and PrimeVue. Test files that use it run
 * with the happy-dom environment.
 */
import {afterEach} from 'vitest';
import {enableAutoUnmount, mount} from '@vue/test-utils';
import {createPinia, setActivePinia} from 'pinia';
import PrimeVue from 'primevue/config';

enableAutoUnmount(afterEach);

export function mountWithApp(component, options = {}) {
    const pinia = createPinia();
    setActivePinia(pinia);
    return mount(component, {
        ...options,
        global: {
            ...options.global,
            plugins: [pinia, PrimeVue],
            directives: {tooltip: {}}
        }
    });
}
