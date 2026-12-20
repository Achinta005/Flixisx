import test from 'node:test'
import assert from 'node:assert/strict'
import { chromium } from 'playwright'
import { preview } from 'vite'
import { groupBy, inFolder, parseFolder, parseTaste, parseTrack } from '../src/domain/media.ts'

const song = { _id:'a', title:'Velvet Static', artist:'Mira', album:'Night', folderId:'music', duration:240 }
const other = { ...song, _id:'b', title:'Ocean', artist:'Sky', album:'Rain' }
const movie = { _id:'m', title:'Europa', kind:'video', folderId:'deep', duration:4000, mimeType:'video/mp4' }
const folders = [{ _id:'music', name:'Music' },{ _id:'films', name:'Films', kind:'video' },{_id:'deep', name:'Deep space', kind:'video', parentId:'films'}]

test('nested video categories, grouping and YouTube metadata', () => {
  const library = [song,other,movie].map(parseTrack)
  const categories = folders.map(parseFolder)
  assert.deepEqual(inFolder(categories[1],categories,library),[library[2]])
  assert.deepEqual(groupBy(library.slice(0,2),'artist').map(([name]) => name),['Mira','Sky'])
  const [liked] = parseTaste({liked:[{id:'abcdefghijk', title:'Echoes'}]})
  assert.equal(liked.id,'youtube:abcdefghijk')
  assert.equal(liked.youtubeVideoId,'abcdefghijk')
})

test('library flows in the built app with a local fixture account', async t => {
  const server = await preview({preview:{host:'127.0.0.1',port:0,open:false}})
  t.after(() => server.close())
  const browser = await chromium.launch({executablePath:process.env.CHROMIUM_PATH || undefined})
  t.after(() => browser.close())
  const page = await browser.newPage({viewport:{width:390,height:844}})
  page.setDefaultTimeout(4500)
  const errors = []
  const writes = []
  page.on('pageerror', error => errors.push(error.message))
  const playlist = { _id:'night', name:'Late Night', trackCount:2, tracks:[song,other] }
  const fixture = {
    'auth/login': {data:{user:{id:'test'},session:{access_token:'test', refresh_token:'refresh'}}},
    tracks:[song,other,movie], folders, favourites:{songs:[],playlistIds:[]},
    playlists:[playlist], 'playlists/night':playlist, 'youtube/status':{connected:false},
    'drive/connections':[{id:'d',email:'test@example.invalid',canUpload:true,roots:[{name:'Film',id:'r'}]}],
    'drive/connections/d/folders':[{id:'r',name:'Film'}],
    'drive/upload/session':{url:'https://www.googleapis.com/upload/drive/v3/files?upload_id=test',trackId:'t',fileId:'f'},
  }
  await page.route('**/*', route => {
    const request = route.request()
    const url = new URL(request.url())
    if (url.hostname === '127.0.0.1') return route.continue()
    const path = url.pathname.split('/api/flixisx/')[1]
    const method = request.method()
    if (path === undefined && url.searchParams.get('upload_id') !== 'test') return route.abort()
    if (method !== 'GET' && method !== 'OPTIONS') {
      const json = request.headers()['content-type']?.startsWith('application/json')
      writes.push([method,path ?? 'drive-put',json ? request.postDataJSON() : undefined,request.headers().authorization])
    }
    return route.fulfill({headers:{'Access-Control-Allow-Origin':'*','Access-Control-Allow-Headers':'Authorization,Content-Type',
      'Access-Control-Allow-Methods':'GET,POST,PATCH,PUT,DELETE,OPTIONS'}, json:fixture[path] ?? {}})
  })
  const role = (type,name) => page.getByRole(type,{ name, exact:true }).filter({visible:true}).first()
  const click = name => role('button',name).click()
  const link = name => role('link',name).click()
  const waitDialog = () => page.locator('dialog').waitFor({state:'detached'})
  const origin = server.resolvedUrls.local[0]
  await page.goto(origin + '#music/home')
  await page.getByLabel('Email').fill('test@example.invalid')
  await page.getByLabel('Password',{exact:true}).fill('test')
  await page.locator('form button[type=submit]').click()
  await role('heading','Music Home').waitFor()
  await link('Library')
  await click('Artists')
  await page.locator('.playlist-card').first().click()
  await role('heading','Mira').waitFor()
  await link('Library')
  await click('Select songs')
  await click('Select all')
  await click('2 selected')
  await click('Add to playlist')
  await click('Late Night')
  await waitDialog()
  assert.deepEqual(writes.at(-1).slice(0,3),['POST','playlists/night/tracks',{trackIds:['a','b']}])
  await link('Playlists')
  await page.locator('.playlist-card').first().click()
  await click('Options for Ocean')
  await click('Move up')
  await waitDialog()
  assert.deepEqual(writes.at(-1).slice(0,3),['PATCH','playlists/night/order',{trackIds:['b','a']}])
  await Promise.all([
    page.waitForResponse(response => response.url().endsWith('favourites/toggle')),
    click('Favourite playlist')
  ])
  assert.equal(writes.at(-1)[2].kind,'playlist')
  await link('Movies')
  await click('Watchlist')
  await page.reload()
  await click('Saved')
  await link('Categories')
  await page.locator('.folder-card').first().click()
  await page.locator('.media-card.video').waitFor()
  await page.setViewportSize({width:1440,height:900})
  await link('Settings')
  await click('Choose folders')
  await page.getByRole('checkbox').waitFor()
  await click('Save and sync')
  await waitDialog()
  assert.deepEqual(writes.at(-1).slice(0,3),['PUT','drive/connections/d/roots',{roots:[{id:'r',name:'Film'}]}])
  for (const video of [true,false]) {
    if (!video) await link('Music')
    await link('Upload')
    await page.waitForSelector('.picker:enabled')
    await page.locator('input[type=file]').setInputFiles({name:video?'test.mp4':'test.mp3',mimeType:video?'video/mp4':'audio/mpeg',buffer:Buffer.from('test')})
    await click('Upload · 1')
    await page.locator('.setting small').filter({hasText:'Saved'}).nth(video ? 0 : 1).waitFor()
    assert.equal(writes.at(-1)[1],video ? 'drive/upload/complete':'upload')
    if (video) assert.deepEqual(writes.at(-2),['PUT','drive-put',undefined,undefined])
  }
  for (const width of [320,390,768,900,1440]) {
    await page.setViewportSize({width,height:844})
    for (const path of ['music/home','music/library','music/playlists/night','movies/home','movies/library','movies/settings']) {
      await page.goto(origin + '#/' + path)
      await page.waitForSelector('main h1')
      await page.evaluate(() => document.fonts.ready)
      const overflow = await page.evaluate(() => ['.app-topbar','.workspace','.app-shell'].filter(key => {
        const el = document.querySelector(key)
        return el.scrollWidth > el.clientWidth + 1
      }))
      assert.deepEqual(overflow,[],path + ' at ' + width)
    }
  }
  await click('Sign out')
  await page.locator('.auth-card').waitFor()
  assert.deepEqual(errors,[])
})

test('Android bridge UI handles downloads, playback updates, Back and offline restart', async t => {
  const server = await preview({preview:{host:'127.0.0.1',port:0,open:false}})
  t.after(() => server.close())
  const browser = await chromium.launch({executablePath:process.env.CHROMIUM_PATH || undefined})
  t.after(() => browser.close())
  const page = await browser.newPage({viewport:{width:392,height:852},hasTouch:true,isMobile:true})
  page.setDefaultTimeout(4500)
  const errors = []
  page.on('pageerror', error => errors.push(error.message))
  await page.addInitScript(data => {
    const methods = ['account','legacyLibrary','request','playbackState','loadPlayback','offlineFiles','download','setWifiOnly','searchYoutube']
      .map(name => ({name,rtype:'promise'})).concat([{name:'addListener'},{name:'removeListener'}])
    const listeners = window.fixtureListeners = {}
    window.androidBridge = {}
    window.Capacitor = {
      PluginHeaders: [{name:'FlixisxNative',methods},{name:'App',methods}],
      nativeCallback: (_,method,options,callback) => {
        if (method === 'addListener') listeners[options.eventName] = callback
        return options.eventName
      },
      nativePromise: async (_,method,args) => {
        switch (method) {
          case 'account': return {account:{id:'demo',email:'phone@example.invalid'}}
          case 'legacyLibrary': return {owner:'demo',tracks:data.tracks,vprogress:'m:0.25',watchlist:'m'}
          case 'request':
            if (!navigator.onLine) throw new Error('Offline')
            return {status:200,body:JSON.stringify(data[args.path] ?? {})}
          case 'offlineFiles': return {ids:JSON.parse(localStorage.getItem('fixture.files') ?? '[]'),wifiOnly:localStorage.wifiOnly === 'true'}
          case 'setWifiOnly': localStorage.wifiOnly = args.enabled; return
          case 'download': localStorage.setItem('fixture.files',JSON.stringify([args.id])); return
          case 'playbackState': return {items:[],index:-1,position:0,duration:0}
          case 'loadPlayback':
            listeners.playbackChanged({...args,playing:true,duration:240})
            listeners.positionChanged({index:args.index,position:71})
            return
          case 'searchYoutube': return {tracks:[{...data.tracks[0],title:'Online song',_id:'youtube:abcdefghijk',youtubeVideoId:'abcdefghijk'}]}
          default: throw new Error('Unexpected call to ' + method)
        }
      }
    }
  }, { tracks:[song,other,movie], folders, playlists:[] })
  const origin = server.resolvedUrls.local[0]
  await page.goto(origin+'#/music/library')
  await page.getByLabel('Options for Velvet Static').click()
  const imported = await page.evaluate(() => Object.entries(localStorage).find(([key]) => key.startsWith('flixisx.web.progress.'))?.[1])
  assert.deepEqual(JSON.parse(imported), {m:1000})
  await page.getByText('Keep offline',{exact:true}).click()
  await page.locator('.track-title [aria-label=Downloaded]').waitFor()
  await page.getByLabel('Play Velvet Static').click()
  await page.getByLabel('Now playing: Velvet Static').click()
  await page.locator('dialog').getByText('1:11').waitFor()
  await page.evaluate(() => window.fixtureListeners.backButton({canGoBack:true}))
  await page.locator('dialog').waitFor({state:'detached'})
  await page.locator('.bottom-dock a[href$=settings]').click()
  await page.getByRole('checkbox').click()
  await page.waitForFunction(() => localStorage.wifiOnly === 'true' && document.querySelector('input[type=checkbox]:enabled')?.checked)
  await page.locator('.bottom-dock a[href$=search]').click()
  await page.locator('.mobile-search input').fill('Online')
  await page.getByRole('button',{name:'Play Online song'}).waitFor()
  // The WebView loads the local Vite bundle even without network access.
  await page.addInitScript(() => Object.defineProperty(navigator,'onLine',{value:false}))
  await page.goto(origin+'#/music/downloads')
  await page.reload()
  await page.getByLabel('Play Velvet Static').waitFor()
  assert.equal(await page.locator('.track-row').count(),1)
  assert.deepEqual(errors,[])
})
