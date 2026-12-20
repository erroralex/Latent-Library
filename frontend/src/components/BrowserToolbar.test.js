// @vitest-environment happy-dom
import {beforeEach, describe, expect, it, vi} from 'vitest';
import {nextTick} from 'vue';
import Dropdown from 'primevue/dropdown';
import {useBrowserStore} from '@/stores/browser';
import {mountWithApp} from '@/test/mount';
import BrowserToolbar from './BrowserToolbar.vue';

vi.mock('@/services/api', () => ({default: {}, authenticatedUrl: url => url, patchImageMetadata: vi.fn()}));

const confirm = {require: vi.fn()};
vi.mock('primevue/useconfirm', () => ({useConfirm: () => confirm}));

beforeEach(() => confirm.require.mockReset());

async function toolbar(state = {}, options = {}) {
    const wrapper = mountWithApp(BrowserToolbar, options);
    const store = useBrowserStore();
    store.$patch(state);
    await nextTick();
    return {wrapper, store};
}

// PrimeVue's buttons here are icon only, so they are found by their icon.
const button = (wrapper, icon) => wrapper.findAll('button').find(b => b.find(`.lucide-${icon}`).exists());

describe('BrowserToolbar', () => {
    it('searches on Enter and clears the search', async () => {
        const {wrapper, store} = await toolbar();
        const search = vi.spyOn(store, 'search').mockImplementation(() => {});
        const clear = vi.spyOn(store, 'clearSearch').mockImplementation(() => {});
        const input = wrapper.get('input[placeholder="Search..."]');
        await input.setValue('castle');
        await input.trigger('keyup', {key: 'Enter'});
        expect(search).toHaveBeenCalledWith('castle', true);
        await wrapper.get('.search-clear').trigger('click');
        expect(clear).toHaveBeenCalledOnce();
    });

    it('asks before including subfolders, but not before leaving them out', async () => {
        const {wrapper, store} = await toolbar({lastFolderPath: '/lib', recursiveView: false});
        const toggle = vi.spyOn(store, 'toggleRecursiveView').mockImplementation(() => {});
        await button(wrapper, 'network').trigger('click');
        expect(toggle).not.toHaveBeenCalled();
        confirm.require.mock.calls[0][0].accept();
        expect(toggle).toHaveBeenCalledOnce();

        store.recursiveView = true;
        await button(wrapper, 'network').trigger('click');
        expect(toggle).toHaveBeenCalledTimes(2);
        expect(confirm.require).toHaveBeenCalledOnce();
    });

    it('offers the panel toggles only in the browser view', async () => {
        const {wrapper, store} = await toolbar({viewMode: 'gallery'});
        expect(button(wrapper, 'tags')).toBeUndefined();
        expect(wrapper.find('input[type="range"]').exists()).toBe(true);

        store.viewMode = 'browser';
        await nextTick();
        expect(button(wrapper, 'tags')).toBeDefined();
        expect(wrapper.find('input[type="range"]').exists()).toBe(false);
    });

    it('shows indexing progress, then the result', async () => {
        const {wrapper, store} = await toolbar({isIndexing: true, filesProcessed: 2, totalFilesToScan: 9});
        expect(wrapper.text()).toContain('Indexing: 2 / 9');
        store.isIndexing = false;
        await nextTick();
        expect(wrapper.text()).toContain('Indexed: 9 files');
    });

    it('releases dropdown focus after mouse use, not after keyboard use', async () => {
        const {wrapper} = await toolbar({}, {attachTo: document.body});
        const dropdown = wrapper.findAllComponents(Dropdown)[0];
        const group = dropdown.element.closest('.justify-content-center');
        const hideWithFocusAfter = event => {
            group.dispatchEvent(new Event(event));
            const input = wrapper.get('input[placeholder="Search..."]').element;
            input.focus();
            dropdown.vm.$emit('hide');
            return document.activeElement === input;
        };
        expect(hideWithFocusAfter('pointerdown')).toBe(false);
        expect(hideWithFocusAfter('keydown')).toBe(true);
    });
});
