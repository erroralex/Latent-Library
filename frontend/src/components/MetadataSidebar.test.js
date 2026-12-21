// @vitest-environment happy-dom
import {beforeEach, describe, expect, it, vi} from 'vitest';
import {nextTick} from 'vue';
import {flushPromises} from '@vue/test-utils';
import {useBrowserStore} from '@/stores/browser';
import {mountWithApp} from '@/test/mount';
import MetadataSidebar from './MetadataSidebar.vue';

vi.mock('@/services/api', () => ({default: {}, authenticatedUrl: url => url, patchImageMetadata: vi.fn()}));

const toast = {add: vi.fn()};
vi.mock('primevue/usetoast', () => ({useToast: () => toast}));

const metadata = {
    Prompt: 'a lighthouse at dusk',
    custom_prompt: 'a lighthouse at dawn',
    Negative: 'blurry',
    Model: 'sdxl',
    Loras: 'detail:0.8, <lora:grain:0.3>'
};

beforeEach(() => toast.add.mockReset());

async function sidebar() {
    const wrapper = mountWithApp(MetadataSidebar);
    const store = useBrowserStore();
    store.$patch({selectedFile: 'C:\\art\\one.png', currentMetadata: {...metadata}, currentRating: 2});
    await nextTick();
    return {wrapper, store};
}

const button = (wrapper, icon) => wrapper.findAll('button').find(b => b.find(`.lucide-${icon}`).exists());

describe('MetadataSidebar', () => {
    it('shows the file, its overrides and its LoRAs as tags', async () => {
        const {wrapper} = await sidebar();
        expect(wrapper.text()).toContain('one.png');
        expect(wrapper.text()).toContain('a lighthouse at dawn');
        expect(wrapper.text()).not.toContain('a lighthouse at dusk');
        expect(wrapper.text()).toContain('(Custom Override)');
        expect(wrapper.text()).toContain('blurry');
        expect(wrapper.findAll('.lora-chip').map(c => c.text())).toEqual(['<lora:detail:0.8>', '<lora:grain:0.3>']);
    });

    it('sets and resets the rating', async () => {
        const {wrapper, store} = await sidebar();
        const rate = vi.spyOn(store, 'setRating').mockImplementation(() => {});
        expect(wrapper.findAll('.star-btn.text-yellow-500')).toHaveLength(2);
        await wrapper.findAll('.star-btn')[3].trigger('click');
        await wrapper.findAll('span').find(s => s.text() === 'Reset').trigger('click');
        expect(rate.mock.calls).toEqual([[4], [0]]);
    });

    it('saves what was edited and leaves edit mode', async () => {
        const {wrapper, store} = await sidebar();
        const update = vi.spyOn(store, 'updateMetadata').mockResolvedValue();
        await button(wrapper, 'pencil').trigger('click');
        await wrapper.get('textarea[placeholder^="Add your personal notes"]').setValue('keep');
        await button(wrapper, 'check').trigger('click');
        await flushPromises();
        expect(update).toHaveBeenCalledWith({
            userNotes: 'keep',
            customPrompt: 'a lighthouse at dawn',
            customNegativePrompt: 'blurry',
            customModel: 'sdxl'
        });
        expect(wrapper.find('textarea').exists()).toBe(false);
    });

    it('labels every edit field', async () => {
        const {wrapper} = await sidebar();
        await button(wrapper, 'pencil').trigger('click');
        const names = wrapper.findAll('textarea, input.p-inputtext')
            .map(field => wrapper.find(`label[for="${field.attributes('id')}"]`))
            .map(label => label.exists() && label.text());
        expect(names).toEqual(['User Notes', 'Custom Prompt Override',
            'Custom Negative Prompt Override', 'Custom Model Override']);
    });

    it('stays in edit mode and says so when saving fails', async () => {
        const {wrapper, store} = await sidebar();
        vi.spyOn(store, 'updateMetadata').mockRejectedValue(new Error('no'));
        await button(wrapper, 'pencil').trigger('click');
        await button(wrapper, 'check').trigger('click');
        await flushPromises();
        expect(wrapper.find('textarea').exists()).toBe(true);
        expect(toast.add).toHaveBeenCalledWith(expect.objectContaining({severity: 'error'}));
    });
});
