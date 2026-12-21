// @vitest-environment happy-dom
import {afterEach, describe, expect, it, vi} from 'vitest';
import {enableAutoUnmount, flushPromises, shallowMount} from '@vue/test-utils';
import {createPinia, setActivePinia} from 'pinia';
import {createMemoryHistory, createRouter} from 'vue-router';
import PrimeVue from 'primevue/config';
import ToastService from 'primevue/toastservice';
import {useBrowserStore} from '@/stores/browser';
import ImageBrowserView from './ImageBrowserView.vue';

vi.mock('@/services/api', () => ({default: {get: vi.fn(async () => ({data: []}))}}));

enableAutoUnmount(afterEach);

/** Mounts the view as a page load does: before the router has finished its first navigation. */
async function loadPage(url) {
    const pinia = createPinia();
    setActivePinia(pinia);
    const store = useBrowserStore();
    for (const action of ['initialize', 'loadCollection', 'loadFilters', 'search']) {
        vi.spyOn(store, action).mockResolvedValue();
    }
    const history = createMemoryHistory();
    history.replace(url);
    const router = createRouter({history, routes: [{path: '/', component: ImageBrowserView}]});
    shallowMount(ImageBrowserView, {global: {plugins: [pinia, router, PrimeVue, ToastService]}});
    await flushPromises();
    return {store, router};
}

describe('ImageBrowserView on page load', () => {
    it('opens the collection named in the address, not the last folder', async () => {
        const {store} = await loadPage('/?collection=Portraits');
        expect(store.initialize).not.toHaveBeenCalled();
        expect(store.loadCollection.mock.calls).toEqual([['Portraits']]);
    });

    it('opens the last folder without one, and a collection chosen later', async () => {
        const {store, router} = await loadPage('/');
        expect(store.initialize).toHaveBeenCalledOnce();
        await router.push('/?collection=Portraits');
        await flushPromises();
        expect(store.loadCollection.mock.calls).toEqual([['Portraits']]);
    });
});
