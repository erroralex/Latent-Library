// @vitest-environment happy-dom
import {afterEach, beforeEach, describe, expect, it, vi} from 'vitest';
import {nextTick} from 'vue';
import {useBrowserStore} from '@/stores/browser';
import {mountWithApp} from '@/test/mount';
import VirtualGallery from './VirtualGallery.vue';

vi.mock('@/services/api', () => ({default: {}, authenticatedUrl: url => url, patchImageMetadata: vi.fn()}));

const files = Array.from({length: 1000}, (_, n) => ({path: `/lib/${n}.png`}));

beforeEach(() => {
    vi.stubGlobal('IntersectionObserver', class {
        observe() {}
        unobserve() {}
        disconnect() {}
    });
    vi.stubGlobal('ResizeObserver', class {
        observe() {}
        disconnect() {}
    });
    // The test DOM has no layout: give the gallery room for four 200 px columns and two rows.
    vi.spyOn(HTMLElement.prototype, 'clientWidth', 'get').mockReturnValue(900);
    vi.spyOn(HTMLElement.prototype, 'clientHeight', 'get').mockReturnValue(400);
});

afterEach(() => {
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
});

async function gallery(state) {
    const wrapper = mountWithApp(VirtualGallery);
    const store = useBrowserStore();
    store.$patch({files, cardSize: 200, hasMore: true, ...state});
    await nextTick();
    return {wrapper, store};
}

const cards = wrapper => wrapper.findAll('.image-card-wrapper');

describe('VirtualGallery', () => {
    it('mounts only the rows near the viewport but keeps the full height', async () => {
        const {wrapper} = await gallery();
        expect(wrapper.vm.gridCols).toBe(4);
        expect(cards(wrapper)).toHaveLength(16);
        // 250 rows of 200 px with 8 px between them.
        expect(wrapper.get('.relative > .relative').element.style.height).toBe('51992px');
    });

    it('mounts other rows after scrolling', async () => {
        vi.stubGlobal('requestAnimationFrame', callback => callback() ?? 0);
        const {wrapper} = await gallery();
        wrapper.element.scrollTop = 208 * 100;
        await wrapper.trigger('scroll');
        expect(wrapper.text()).toContain('400.png');
        expect(cards(wrapper)[0].text()).toBe('392.png');
    });

    it('selects with the modifier keys that were held', async () => {
        const {wrapper, store} = await gallery();
        const select = vi.spyOn(store, 'selectFile').mockImplementation(() => {});
        await cards(wrapper)[1].trigger('click', {ctrlKey: true});
        await cards(wrapper)[2].trigger('click', {shiftKey: true});
        expect(select.mock.calls).toEqual([[files[1], true, false], [files[2], false, true]]);
    });

    it('opens an image in the browser view on double click', async () => {
        const {wrapper, store} = await gallery({viewMode: 'gallery'});
        vi.spyOn(store, 'selectFile').mockImplementation(() => {});
        await cards(wrapper)[0].trigger('dblclick');
        expect(store.viewMode).toBe('browser');
        expect(store.isSidebarOpen).toBe(true);
    });

    it('says when the library ends and when a folder is empty', async () => {
        const {wrapper, store} = await gallery({hasMore: false});
        expect(wrapper.text()).toContain('End of library');
        store.$patch({files: []});
        await nextTick();
        expect(wrapper.text()).toContain('No images found in this folder.');
    });
});
