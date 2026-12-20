import {afterEach, beforeEach, describe, expect, it, vi} from 'vitest';
import {createPinia, setActivePinia} from 'pinia';
import api from '../services/api';
import {useBrowserStore} from './browser';

vi.mock('../services/api', () => ({
    default: {get: vi.fn(), post: vi.fn()},
    authenticatedUrl: url => url,
    patchImageMetadata: vi.fn()
}));

const LIB = '/lib';
const image = (name, modified = 0) => ({path: `${LIB}/${name}`, modified, rating: 0});
const images = (count, prefix = 'i') => Array.from({length: count}, (_, n) => image(`${prefix}${n}.png`, n + 1));
const pageOf = (all, page, size) => ({
    content: all.slice(page * size, (page + 1) * size),
    last: (page + 1) * size >= all.length,
    totalPages: Math.ceil(all.length / size)
});

// A fake backend: `folder` maps a sort to that listing, `found` answers searches.
let folder;
let found;
const scans = () => api.post.mock.calls.filter(([url]) => url === '/library/scan').map(call => call[2].params);
const searches = () => api.get.mock.calls.filter(([url]) => url === '/images/search').map(call => call[1].params);

function deferred() {
    let resolve;
    const promise = new Promise(r => resolve = r);
    return {promise, resolve};
}

let store;

beforeEach(() => {
    vi.stubGlobal('Image', class {});
    setActivePinia(createPinia());
    folder = {NEWEST: images(250), NAME_ASC: images(250, 'n')};
    found = images(150, 's');

    api.get.mockReset().mockImplementation(async (url, config) => {
        if (url === '/images/search') {
            return {data: found.slice(config.params.page * config.params.size, (config.params.page + 1) * config.params.size)};
        }
        if (url === '/system/sort') return {data: {sort: 'NEWEST'}};
        return {data: {}};
    });
    api.post.mockReset().mockImplementation(async (url, body, config) => {
        if (url !== '/library/scan') return {data: {}};
        const {sort, page, size} = config.params;
        return {data: pageOf(folder[sort], page, size)};
    });

    store = useBrowserStore();
});

describe('sorting', () => {
    it('reorders a folder without re-indexing it, and saves the choice', async () => {
        await store.loadFolder(LIB);
        await store.setSort('NAME_ASC');

        expect(api.post).toHaveBeenCalledWith('/system/sort', null, {params: {sort: 'NAME_ASC'}});
        expect(scans().at(-1)).toMatchObject({sort: 'NAME_ASC', page: 0, skipIndex: true});
        expect(store.files[0].path).toBe(`${LIB}/n0.png`);
    });

    it('keeps search results and filters when the sort changes', async () => {
        store.selectedModel = 'flux';
        await store.search('cat');
        await store.setSort('NAME_ASC');

        expect(searches().at(-1)).toMatchObject({query: 'cat', model: 'flux', sort: 'NAME_ASC', page: 0});
    });

    it('drops a page that was requested before the list was reloaded', async () => {
        await store.loadFolder(LIB);
        const save = deferred();
        const answer = api.post.getMockImplementation();
        api.post.mockImplementation((url, ...rest) => url === '/system/sort' ? save.promise : answer(url, ...rest));

        const change = store.setSort('NAME_ASC');
        const more = store.loadMoreImages();
        save.resolve({data: {}});
        await Promise.all([change, more]);

        expect(store.files).toHaveLength(100);
        expect(store.page).toBe(0);
    });
});

describe('paging', () => {
    it('keeps the collection and filters on later pages', async () => {
        store.selectedRating = '4';
        await store.loadCollection('Mine');
        await store.loadMoreImages();

        expect(searches().at(-1)).toMatchObject({collection: 'Mine', rating: '4', page: 1});
        expect(store.files).toHaveLength(150);
        expect(store.hasMore).toBe(false);
    });

    it('pages a folder listing from the folder, even with a filter left selected', async () => {
        store.selectedModel = 'flux';
        await store.loadFolder(LIB);
        await store.loadMoreImages();

        expect(searches()).toHaveLength(0);
        expect(scans().at(-1)).toMatchObject({page: 1, skipIndex: true});
    });
});

describe('Auto-Show Latest', () => {
    // Loads the folder under `sort` and lets one poll record what is newest.
    async function watch(sort) {
        store.sortOrder = sort;
        store.sortLoaded = true;
        await store.loadFolder(LIB);
        store.toggleAutoShowLatest();
        await store.refreshCurrentFolder();
    }

    const arrive = (file, position) => {
        folder.NEWEST = [file, ...folder.NEWEST];
        folder.NAME_ASC.splice(position, 0, file);
    };

    beforeEach(() => {
        folder.NEWEST = [...folder.NEWEST].reverse();
    });

    it('selects a new image under the newest-first sort', async () => {
        await watch('NEWEST');
        arrive(image('new.png', 1000), 0);
        await store.refreshCurrentFolder();

        expect(store.selectedFile).toBe(`${LIB}/new.png`);
    });

    it('loads pages until a new image is listed under another sort', async () => {
        folder.NAME_ASC = images(2500, 'n');
        await watch('NAME_ASC');
        arrive(image('new.png', 5000), 1500);
        await store.refreshCurrentFolder();

        expect(store.selectedFile).toBe(`${LIB}/new.png`);
        expect(store.files.some(f => f.path === `${LIB}/new.png`)).toBe(true);
        expect(store.sortOrder).toBe('NAME_ASC');
        expect(store.page).toBe(19);
    });

    it.each(['NEWEST', 'NAME_ASC'])('does not move when the newest image is deleted (%s)', async (sort) => {
        await watch(sort);
        const selected = store.selectedFile;
        folder.NEWEST = folder.NEWEST.slice(1);
        await store.refreshCurrentFolder();

        expect(store.selectedFile).toBe(selected);
    });

    it('leaves search results alone', async () => {
        await watch('NEWEST');
        await store.search('cat');
        arrive(image('new.png', 1000), 0);
        await store.refreshCurrentFolder();

        expect(store.files[0].path).toBe(`${LIB}/s0.png`);
    });
});

describe('filters', () => {
    // The server answers the status poll with `indexing`, and knows one model once `indexed`.
    let indexing;
    let indexed;

    beforeEach(() => {
        vi.useFakeTimers();
        indexing = false;
        indexed = false;
        api.get.mockImplementation(async url => {
            if (url === '/library/indexing-status') {
                return {data: {isIndexing: indexing, totalFiles: 250, processedFiles: 0}};
            }
            if (url === '/images/filters') {
                return {data: {models: indexed ? ['flux'] : [], samplers: [], loras: []}};
            }
            return {data: {sort: 'NEWEST'}};
        });
    });

    afterEach(() => {
        store.stopIndexingPoll();
        vi.useRealTimers();
    });

    it('reloads them when a new folder has been indexed', async () => {
        indexing = true;
        await store.loadFolder(LIB);
        store.startIndexingPoll();
        await vi.advanceTimersByTimeAsync(500);
        indexing = false;
        indexed = true;
        await vi.advanceTimersByTimeAsync(500);

        expect(store.availableModels).toEqual(['All', 'flux']);
    });

    it('reloads them when indexing starts and ends between two polls', async () => {
        store.startIndexingPoll();
        await store.loadFolder(LIB);
        await vi.advanceTimersByTimeAsync(500);
        indexed = true;
        await vi.advanceTimersByTimeAsync(2000);

        expect(store.availableModels).toEqual(['All', 'flux']);
    });
});

describe('initialize', () => {
    afterEach(() => {
        clearInterval(store.refreshInterval);
        clearInterval(store.indexingPollInterval);
    });

    it('opens the given collection instead of the last folder', async () => {
        const answer = api.get.getMockImplementation();
        api.get.mockImplementation(async (url, config) =>
            url === '/system/last-folder' ? {data: {path: LIB}} : answer(url, config));

        await store.initialize('Portraits');

        expect(store.activeCollection).toBe('Portraits');
        expect(scans()).toEqual([]);
        expect(store.lastFolderPath).toBe(LIB);
    });
});
