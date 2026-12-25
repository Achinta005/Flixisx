// Refresh with `node desktop/assets/icons.cjs` after installing the web dependencies.
// Rust only needs the resulting sprite sheet. Keep this list in sync with Icon.
const web = require('module').createRequire(__dirname + '/../../web/package.json');
const {createElement} = web('react');
const {renderToStaticMarkup} = web('react-dom/server');
const icons = web('lucide-react');
const sharp = web('sharp');
const names = [
  'House', 'Library', 'Heart', 'ListMusic', 'Settings', 'Music2', 'Clapperboard', 'Search',
  'RefreshCw', 'ChevronLeft', 'ChevronRight', 'Play', 'Pause', 'Shuffle', 'SkipBack', 'SkipForward',
  'RotateCcw', 'RotateCw', 'Volume2', 'VolumeX', 'ListVideo', 'SlidersHorizontal', 'X', 'Ellipsis',
  'Heart', 'ArrowRight', 'Folder', 'AudioLines', 'Disc3', 'ListPlus', 'Check', 'ArrowLeft',
  'CirclePlay', 'Plus', 'FolderPlus', 'Upload', 'Trash2', 'ExternalLink', 'UserRound', 'ListMinus',
  'Maximize', 'Minimize', 'Captions', 'Link2', 'Unlink', 'MonitorPlay', 'Gauge', 'Headphones',
];
const size = 40;
const sprites = names.map((name,i) => {
  const solid = [11,12,14,15,24].includes(i);
  const svg = renderToStaticMarkup(createElement(icons[name], {
    color:'white', size, strokeWidth: solid ? 1.6 : 1.9, fill:solid ? 'white' : 'none'
  }));
  return {input: Buffer.from(svg), left: i % 8 * size, top: Math.floor(i / 8) * size};
});
sharp({create:{width:size * 8,height:size * 6,channels:4,background:'#0000'}})
  .composite(sprites).png().toFile(__dirname + '/icons.png');
