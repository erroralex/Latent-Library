// @vitest-environment happy-dom
import {afterEach, describe, expect, it, vi} from 'vitest';
import {flushPromises} from '@vue/test-utils';
import api from '@/services/api';
import {mountWithApp} from '@/test/mount';
import LDialog from './LDialog.vue';
import LProgressBar from './LProgressBar.vue';
import Titlebar from './Titlebar.vue';

vi.mock('@/services/api', () => ({default: {get: vi.fn()}}));

afterEach(() => {
    vi.useRealTimers();
    delete window.windowAPI;
});

describe('LDialog', () => {
    const pressEscape = () => window.dispatchEvent(new KeyboardEvent('keydown', {key: 'Escape'}));
    const open = async () => {
        const wrapper = mountWithApp(LDialog, {props: {title: 'Confirm'}, slots: {default: 'Sure?'}});
        await wrapper.setProps({visible: true});
        return wrapper;
    };

    it('closes on Escape when mounted already open', () => {
        const wrapper = mountWithApp(LDialog, {props: {title: 'Confirm', visible: true}});
        pressEscape();
        expect(wrapper.emitted('close')).toHaveLength(1);
    });

    it('renders into the body only while visible', async () => {
        const wrapper = await open();
        expect(document.body.querySelector('.l-dialog-body').textContent).toBe('Sure?');
        wrapper.unmount();
        expect(document.body.querySelector('.l-dialog-body')).toBeNull();
    });

    it('closes on Escape, the close button and the backdrop, but not on its own content', async () => {
        const wrapper = await open();
        pressEscape();
        document.body.querySelector('.close-btn').click();
        document.body.querySelector('.l-dialog-scrim').click();
        document.body.querySelector('.l-dialog-body').click();
        expect(wrapper.emitted('close')).toHaveLength(3);
        expect(wrapper.emitted('update:visible')).toEqual([[false], [false], [false]]);
    });

    it('stops listening for Escape once hidden', async () => {
        const wrapper = await open();
        await wrapper.setProps({visible: false});
        pressEscape();
        expect(wrapper.emitted('close')).toBeUndefined();
    });
});

describe('LProgressBar', () => {
    it.each([[1, 3, '33%'], [200, 100, '100%'], [-5, 100, '0%'], [5, 0, '0%']])(
        'shows %i of %i as %s', (value, max, label) => {
            const wrapper = mountWithApp(LProgressBar, {props: {value, max, showLabel: true}});
            expect(wrapper.text()).toBe(label);
            expect(wrapper.get('.l-progress-fill').element.style.width).toBe(label);
        });
});

describe('Titlebar', () => {
    it('follows the health of the backend', async () => {
        vi.useFakeTimers();
        api.get.mockReset().mockResolvedValue({status: 200});
        const wrapper = mountWithApp(Titlebar);
        await flushPromises();
        expect(wrapper.text()).toContain('Backend: Online');

        api.get.mockRejectedValue(new Error('down'));
        await vi.advanceTimersByTimeAsync(10000);
        expect(wrapper.text()).toContain('Backend: Offline');
    });

    it('drives the shell window', async () => {
        vi.useFakeTimers();
        api.get.mockReset().mockResolvedValue({status: 200});
        window.windowAPI = {minimize: vi.fn(), maximize: vi.fn(), close: vi.fn()};
        const wrapper = mountWithApp(Titlebar);
        for (const title of ['Minimize', 'Maximize', 'Close']) {
            await wrapper.get(`button[title="${title}"]`).trigger('click');
        }
        for (const action of Object.values(window.windowAPI)) expect(action).toHaveBeenCalledOnce();
    });
});
