import test from 'node:test'
import assert from 'node:assert/strict'
import { importLibrary, libraryKey } from '../src/platform/upgrade.ts'

const base = 'https://example.invalid/api/flixisx/'
const fixture = {
  owner: 'A',
  tracks: [{ _id: 'song' }, { _id: 'film', kind: 'video', duration: 600 }, { _id: 'unknown', kind: 'video' }],
  recent_mix: 'youtube:missing,song',
  watchlist: 'film,wrongAccount,song,film',
  vprogress: 'wrongAccount:0.5,film:0.25,unknown:0.75,film:2,film:NaN,film:0.9:extra',
}
function memory() {
  const items = new Map()
  return {
    items,
    getItem: key => items.get(key) ?? null,
    setItem: (key, value) => items.set(key, value),
    read: name => JSON.parse(items.get(libraryKey(base, 'A', name))),
  }
}

test('v2 import checks the cache owner, filters unknown media and converts movie progress to seconds', async () => {
  const storage = memory()
  await importLibrary(storage, base, 'B', async () => fixture)
  assert.equal(storage.items.size, 0)
  await importLibrary(storage, base, 'A', async () => fixture)
  assert.deepEqual(storage.read('watchlist'), ['film'])
  assert.deepEqual(storage.read('progress'), {film:150})
  assert.deepEqual(storage.read('recent'), [{ _id:'song' }])
  assert.deepEqual(storage.read('cache.tracks'), fixture.tracks)
  await importLibrary(storage, base, 'A', async () => assert.fail('completed import ran twice'))
})

test('a retried download import preserves edits made in v3', async () => {
  const storage = memory()
  await importLibrary(storage, base, 'A', async () => ({ ...fixture, retry:true }))
  storage.setItem(libraryKey(base, 'A', 'watchlist'), '[]')
  await importLibrary(storage, base, 'A', async () => fixture)
  assert.deepEqual(storage.read('watchlist'), [])
  assert.equal(storage.read('imported.v2'), 1)
})
