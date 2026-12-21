// @vitest-environment happy-dom
import {afterEach, describe, expect, it, vi} from 'vitest';
import {enableAutoUnmount, flushPromises, shallowMount} from '@vue/test-utils';
import {createPinia, setActivePinia} from 'pinia';
import {createMemoryHistory, createRouter} from 'vue-router';
import {useBrowserStore} from '@/stores/browser';
import App from './App.vue';

enableAutoUnmount(afterEach);

describe('App on page load', () => {
    it.each([['/?collection=Portraits', 'Portraits'], ['/', undefined]])('initializes for %s', async (url, collection) => {
        const pinia = createPinia();
        setActivePinia(pinia);
        const initialize = vi.spyOn(useBrowserStore(), 'initialize').mockResolvedValue();
        const history = createMemoryHistory();
        history.replace(url);
        const router = createRouter({history, routes: [{path: '/', component: {render: () => null}}]});
        shallowMount(App, {global: {plugins: [pinia, router]}});
        await flushPromises();
        expect(initialize.mock.calls).toEqual([[collection]]);
    });
});
