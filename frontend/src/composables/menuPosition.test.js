import {describe, expect, it} from 'vitest';
import {menuPosition, submenuPlacement} from './menuPosition';

const viewport = {width: 1000, height: 800};
const menu = {width: 200, height: 300};

describe('menuPosition', () => {
    it('opens at the pointer when the menu fits', () => {
        expect(menuPosition({x: 100, y: 100}, menu, viewport)).toEqual({x: 100, y: 100});
    });

    it('opens above and left of the pointer near the bottom right corner', () => {
        expect(menuPosition({x: 900, y: 750}, menu, viewport)).toEqual({x: 700, y: 450});
    });

    it('stays on screen when it fits on neither side of the pointer', () => {
        expect(menuPosition({x: 100, y: 200}, {width: 200, height: 700}, viewport)).toEqual({x: 100, y: 0});
    });
});

describe('submenuPlacement', () => {
    const rect = (left, top) => ({left, top, right: left + 200, bottom: top + 300});

    it('keeps the default when the submenu fits', () => {
        expect(submenuPlacement(rect(100, 100), viewport)).toEqual({toLeft: false, up: 0});
    });

    it('opens to the left and moves up when it would leave the screen', () => {
        expect(submenuPlacement(rect(900, 600), viewport)).toEqual({toLeft: true, up: 100});
    });
});
