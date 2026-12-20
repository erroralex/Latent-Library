/**
 * Layout maths for the gallery grid. Every row has the same height, so the rows that are not
 * rendered can be replaced by exact empty space and the scrollbar covers the whole list.
 */

/** Rows to render for a scroll position: what is visible plus one viewport on each side. */
export function galleryWindow({scrollTop, viewportHeight, count, cols, cardSize, gap}) {
    if (count === 0) return {startRow: 0, endRow: 0, totalHeight: 0};

    const rowHeight = cardSize + gap;
    const rowCount = Math.ceil(count / cols);
    const visibleRows = Math.ceil(viewportHeight / rowHeight) || 1;
    // A list that just got shorter can leave the scroll position past its end.
    const firstVisible = Math.min(Math.floor(Math.max(0, scrollTop) / rowHeight), rowCount - 1);

    return {
        startRow: Math.max(0, firstVisible - visibleRows),
        endRow: Math.min(rowCount, firstVisible + 2 * visibleRows),
        totalHeight: rowCount * rowHeight - gap
    };
}

/** Scroll position that shows the item, with one row of context, moving only if needed. */
export function scrollTopToReveal({index, scrollTop, viewportHeight, cols, cardSize, gap}) {
    const rowHeight = cardSize + gap;
    const top = Math.floor(index / cols) * rowHeight;
    const bottom = top + rowHeight;

    if (top < scrollTop) return Math.max(0, top - rowHeight);
    if (bottom > scrollTop + viewportHeight) return bottom - viewportHeight + rowHeight;
    return scrollTop;
}
