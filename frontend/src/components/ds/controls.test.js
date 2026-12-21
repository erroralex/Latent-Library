// @vitest-environment happy-dom
import {describe, expect, it} from 'vitest';
import {mountWithApp} from '@/test/mount';
import LButton from './LButton.vue';
import LIconButton from './LIconButton.vue';
import LCheckbox from './LCheckbox.vue';
import LSwitch from './LSwitch.vue';
import LInput from './LInput.vue';
import LSelect from './LSelect.vue';
import LSlider from './LSlider.vue';
import SegmentedControl from './SegmentedControl.vue';
import NavItem from './NavItem.vue';

describe.each([['LButton', LButton], ['LIconButton', LIconButton]])('%s', (_, component) => {
    it('emits click', async () => {
        const wrapper = mountWithApp(component, {slots: {default: 'Go'}});
        await wrapper.get('button').trigger('click');
        expect(wrapper.text()).toBe('Go');
        expect(wrapper.emitted('click')).toHaveLength(1);
    });

    it('does not emit when disabled', async () => {
        const wrapper = mountWithApp(component, {props: {disabled: true}});
        expect(wrapper.get('button').element.disabled).toBe(true);
        await wrapper.get('button').trigger('click');
        expect(wrapper.emitted('click')).toBeUndefined();
    });
});

describe('LCheckbox', () => {
    it('reports the new state', async () => {
        const wrapper = mountWithApp(LCheckbox, {props: {label: 'Deep scan'}});
        await wrapper.get('input').setValue(true);
        expect(wrapper.text()).toBe('Deep scan');
        expect(wrapper.emitted('update:modelValue')).toEqual([[true]]);
        expect(wrapper.emitted('change')).toEqual([[true]]);
    });
});

describe('LSwitch', () => {
    it('toggles on click', async () => {
        const wrapper = mountWithApp(LSwitch, {props: {modelValue: true}});
        await wrapper.get('label').trigger('click');
        expect(wrapper.emitted('update:modelValue')).toEqual([[false]]);
    });

    it('ignores clicks when disabled', async () => {
        const wrapper = mountWithApp(LSwitch, {props: {disabled: true}});
        await wrapper.get('label').trigger('click');
        expect(wrapper.emitted('update:modelValue')).toBeUndefined();
    });
});

describe('LInput', () => {
    it('shows the value and reports typing', async () => {
        const wrapper = mountWithApp(LInput, {props: {modelValue: 'old'}});
        expect(wrapper.get('input').element.value).toBe('old');
        await wrapper.get('input').setValue('new');
        expect(wrapper.emitted('update:modelValue')).toEqual([['new']]);
    });
});

describe('LSelect', () => {
    it('selects the value and reports a change', async () => {
        const options = [{label: 'All', value: 'all'}, {label: 'Some', value: 'some'}];
        const wrapper = mountWithApp(LSelect, {props: {options, modelValue: 'some'}});
        expect(wrapper.get('select').element.value).toBe('some');
        await wrapper.get('select').setValue('all');
        expect(wrapper.emitted('update:modelValue')).toEqual([['all']]);
    });
});

describe('LSlider', () => {
    it('reports a number, not the input text', async () => {
        const wrapper = mountWithApp(LSlider, {props: {modelValue: 200, min: 100, max: 400}});
        await wrapper.get('input').setValue('250');
        expect(wrapper.emitted('update:modelValue')).toEqual([[250]]);
    });
});

describe.each([['LInput', LInput, 'input'], ['LSelect', LSelect, 'select'], ['LSlider', LSlider, 'input']])(
    '%s label', (_, component, control) => {
        it('names the control, not the wrapper', () => {
            const wrapper = mountWithApp(component, {props: {ariaLabel: 'Card size'}});
            expect(wrapper.get(control).attributes('aria-label')).toBe('Card size');
            expect(wrapper.attributes('aria-label')).toBeUndefined();
        });
    });

describe('SegmentedControl', () => {
    it('marks the selected option and reports a choice', async () => {
        const options = [{label: 'Split', value: 'split'}, {label: 'Slider', value: 'slider'}];
        const wrapper = mountWithApp(SegmentedControl, {props: {options, modelValue: 'split'}});
        const [split, slider] = wrapper.findAll('button');
        expect(split.classes()).toContain('active');
        expect(slider.classes()).not.toContain('active');
        await slider.trigger('click');
        expect(wrapper.emitted('update:modelValue')).toEqual([['slider']]);
    });
});

describe('NavItem', () => {
    it('shows a count of zero and emits click', async () => {
        const wrapper = mountWithApp(NavItem, {props: {label: 'Favorites', count: 0}});
        expect(wrapper.get('.nav-count').text()).toBe('0');
        await wrapper.trigger('click');
        expect(wrapper.emitted('click')).toHaveLength(1);
    });

    it('leaves the count out when there is none', () => {
        const wrapper = mountWithApp(NavItem, {props: {label: 'Favorites'}});
        expect(wrapper.find('.nav-count').exists()).toBe(false);
    });
});
