// @vitest-environment happy-dom
import {describe, expect, it, vi} from 'vitest';
import {DOMWrapper} from '@vue/test-utils';
import {mountWithApp} from '@/test/mount';
import SettingsModal from './SettingsModal.vue';

const open = () => mountWithApp(SettingsModal, {props: {visible: true, isRecursive: true}});
const body = () => new DOMWrapper(document.body);

describe('SettingsModal', () => {
    it('renders nothing while hidden', () => {
        mountWithApp(SettingsModal, {props: {visible: false}});
        expect(document.body.querySelector('.modal-box-ds')).toBeNull();
    });

    it('reports the scanning toggles', async () => {
        const wrapper = open();
        const [recursive, latest] = body().findAll('input[type="checkbox"]');
        expect(recursive.element.checked).toBe(true);
        await recursive.setValue(false);
        await latest.setValue(true);
        expect(wrapper.emitted('update:isRecursive')).toEqual([[false]]);
        expect(wrapper.emitted('update:autoShowLatest')).toEqual([[true]]);
    });

    it.each([
        ['Open Data Folder', 'openDataFolder'],
        ['Re-index All', 'reindex'],
        ['Clear AI Tags', 'clearTags']
    ])('%s emits %s', async (label, event) => {
        const wrapper = open();
        await body().findAll('button').find(b => b.text() === label).trigger('click');
        expect(wrapper.emitted(event)).toHaveLength(1);
    });

    it.each([
        [true, 1],
        [false, 0]
    ])('asks before wiping the database (answer %s)', async (answer, emitted) => {
        const ask = vi.spyOn(window, 'confirm').mockReturnValue(answer);
        const wrapper = open();
        await body().findAll('button').find(b => b.text() === 'Wipe Database').trigger('click');
        expect(ask).toHaveBeenCalledOnce();
        expect(wrapper.emitted('clearDb') ?? []).toHaveLength(emitted);
        ask.mockRestore();
    });

    it('opens the support page without handing it a window reference', async () => {
        const openWindow = vi.spyOn(window, 'open').mockReturnValue(null);
        open();
        await body().findAll('button').find(b => b.text().includes('Ko-fi')).trigger('click');
        expect(openWindow).toHaveBeenCalledWith('https://ko-fi.com/error_alex', '_blank', 'noopener,noreferrer');
        openWindow.mockRestore();
    });

    it('closes from the button and the backdrop', async () => {
        const wrapper = open();
        await body().get('button[title="Close"]').trigger('click');
        await body().get('.modal-scrim-ds').trigger('click');
        expect(wrapper.emitted('update:visible')).toEqual([[false], [false]]);
    });
});
