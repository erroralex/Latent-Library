/** Where a menu of `size` goes so that it stays on screen: at the pointer, else before it. */
export function menuPosition(point, size, viewport) {
    const along = (at, length, room) => at + length <= room ? at : Math.max(0, at - length);
    return {
        x: along(point.x, size.width, viewport.width),
        y: along(point.y, size.height, viewport.height)
    };
}

/** How to move a submenu that, opened to the right of its item, would take up `rect`. */
export function submenuPlacement(rect, viewport) {
    return {
        toLeft: rect.right > viewport.width,
        up: Math.max(0, Math.min(rect.bottom - viewport.height, rect.top))
    };
}
