// @vitest-environment happy-dom
import {afterEach, describe, expect, it, vi} from 'vitest';
import {flushPromises} from '@vue/test-utils';
import ComparatorView from './ComparatorView.vue';
import api from '@/services/api';
import {mountWithApp} from '@/test/mount';

vi.mock('primevue/usetoast', () => ({useToast: () => ({add: vi.fn()})}));
vi.mock('@/services/api', () => ({default: {get: vi.fn(() => Promise.resolve({data: {}}))}}));

afterEach(() => {
    delete window.electronAPI;
});

describe('ComparatorView', () => {
    it('asks the shell for the path of a dropped file', async () => {
        const file = new File(['x'], 'a.png', {type: 'image/png'});
        window.electronAPI = {getPathForFile: vi.fn(() => 'C:/lib/a.png')};
        const wrapper = mountWithApp(ComparatorView);

        await wrapper.find('.drop-zone-ds').trigger('drop', {dataTransfer: {files: [file]}});
        await flushPromises();

        expect(window.electronAPI.getPathForFile).toHaveBeenCalledWith(file);
        expect(api.get).toHaveBeenCalledWith('/images/metadata', {params: {path: 'C:/lib/a.png'}});
    });
});
