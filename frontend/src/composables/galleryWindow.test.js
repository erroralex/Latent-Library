import {describe, expect, it} from 'vitest';
import {galleryWindow, scrollTopToReveal} from './galleryWindow';

const base = {scrollTop: 0, viewportHeight: 800, count: 5000, cols: 5, cardSize: 160, gap: 8};
const ROW = 168;

describe('galleryWindow', () => {
    it('reserves the height of every row, rendered or not', () => {
        expect(galleryWindow(base).totalHeight).toBe(1000 * ROW - 8);
        expect(galleryWindow({...base, scrollTop: 50_000}).totalHeight).toBe(1000 * ROW - 8);
    });

    it('counts a partly filled last row', () => {
        expect(galleryWindow({...base, count: 11}).totalHeight).toBe(3 * ROW - 8);
    });

    it('renders the visible rows plus one viewport on each side', () => {
        const {startRow, endRow} = galleryWindow({...base, scrollTop: 100 * ROW});
        expect(startRow).toBe(95);
        expect(endRow).toBe(110);
    });

    it('starts at the first row and ends at the last', () => {
        expect(galleryWindow(base).startRow).toBe(0);
        expect(galleryWindow({...base, scrollTop: 1000 * ROW}).endRow).toBe(1000);
    });

    it('still renders rows when the scroll position is past a list that just got shorter', () => {
        const {startRow, endRow} = galleryWindow({...base, count: 20, scrollTop: 90_000});
        expect(startRow).toBe(0);
        expect(endRow).toBe(4);
    });

    it('handles an empty list and a container that is not laid out yet', () => {
        expect(galleryWindow({...base, count: 0})).toEqual({startRow: 0, endRow: 0, totalHeight: 0});
        expect(galleryWindow({...base, viewportHeight: 0}).endRow).toBeGreaterThan(0);
    });
});

describe('scrollTopToReveal', () => {
    const view = {scrollTop: 10 * ROW, viewportHeight: 800, cols: 5, cardSize: 160, gap: 8};

    it('leaves the position alone when the row is fully visible', () => {
        expect(scrollTopToReveal({...view, index: 11 * 5})).toBe(view.scrollTop);
    });

    it('scrolls up to a row above, leaving one row of context', () => {
        expect(scrollTopToReveal({...view, index: 5 * 5})).toBe(4 * ROW);
        expect(scrollTopToReveal({...view, index: 0})).toBe(0);
    });

    it('scrolls down to a row below, leaving one row of context', () => {
        expect(scrollTopToReveal({...view, index: 30 * 5})).toBe(32 * ROW - 800);
    });
});
