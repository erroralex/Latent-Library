// @vitest-environment happy-dom
import {describe, expect, it, vi} from 'vitest';
import {mountWithApp} from '@/test/mount';
import ImageCard from './ImageCard.vue';

vi.mock('@/services/api', () => ({authenticatedUrl: url => url}));

const file = {path: 'C:\\art\\a b.png', rating: 3, model: 'sdxl'};

describe('ImageCard', () => {
    it('asks for the thumbnail of its file and labels it', () => {
        const wrapper = mountWithApp(ImageCard, {props: {file}});
        expect(wrapper.get('img.lazy-image').attributes('src'))
            .toBe('/api/images/thumbnail?path=C%3A%5Cart%5Ca%20b.png');
        expect(wrapper.text()).toContain('a b.png');
        expect(wrapper.text()).toContain('sdxl');
        expect(wrapper.findAll('.text-yellow-500')).toHaveLength(3);
    });

    it('forgets a missing file when the card is reused for another one', async () => {
        const wrapper = mountWithApp(ImageCard, {props: {file}});
        await wrapper.get('img.lazy-image').trigger('error');
        expect(wrapper.text()).toContain('File missing');
        expect(wrapper.find('img').exists()).toBe(false);

        await wrapper.setProps({file: {path: '/art/next.png'}});
        expect(wrapper.text()).not.toContain('File missing');
        expect(wrapper.find('img.lazy-image').exists()).toBe(true);
    });

    it('passes a right click on with its file', async () => {
        const wrapper = mountWithApp(ImageCard, {props: {file}});
        await wrapper.trigger('contextmenu');
        expect(wrapper.emitted('contextmenu')[0][0].file).toEqual(file);
    });
});
