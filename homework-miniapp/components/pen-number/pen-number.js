/** 老师手写的红色数字，用笔画画出来，不依赖字体。 */
const D = [
  'M21 8C8 8 6 26 7 36C8 48 14 54 21 53C31 52 35 38 34 26C33 14 28 7 19 9', 'M12 18C17 15 21 11 23 7C22 22 20 38 19 54',
  'M8 18C9 8 30 4 31 17C32 30 15 40 7 52C16 49 26 50 35 52', 'M9 12C16 5 31 6 29 18C28 26 19 28 16 28C26 27 34 34 31 44C28 55 12 55 7 48',
  'M24 7C18 20 12 30 6 38C16 38 26 37 36 36M27 24C26 35 25 45 24 56', 'M31 9C25 9 18 9 13 9C12 16 11 22 10 28C18 22 33 25 32 39C31 54 14 56 7 48',
  'M28 7C16 14 7 28 8 41C9 54 29 56 31 42C32 30 14 28 9 40', 'M7 11C16 10 26 10 34 9C27 22 20 38 17 55',
  'M28 14C24 5 10 8 12 18C14 28 32 32 31 44C30 56 8 56 9 43C10 32 28 26 28 14', 'M30 16C26 5 9 8 9 20C9 31 26 32 30 17C31 30 28 44 22 55'
];
Component({
  properties: { value: { type: Number, value: 0 }, size: { type: Number, value: 80 }, color: { type: String, value: '#D9281E' }, underline: { type: Boolean, value: false } },
  data: { src: '', width: 40 },
  observers: {
    'value, size, color, underline': function (value, size, color, underline) {
      const ds = String(Math.max(0, value | 0)).split(''), w = ds.length * 34 + 10, h = underline ? 80 : 62;
      const body = ds.map((d, i) => "<path transform='translate(" + (i * 34 + 2) + ' ' + (i % 2 ? 1 : 0) + ")' d='" + D[d] + "'/>").join('')
        + (underline ? "<path d='M4 67C" + w * 0.4 + ' 63 ' + w * 0.7 + ' 63 ' + (w - 4) + " 65M10 75C" + w * 0.4 + ' 71 ' + w * 0.6 + ' 71 ' + (w - 12) + " 72' stroke-width='3.4'/>" : '');
      const svg = "<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 " + w + ' ' + h + "' fill='none' stroke='" + color + "' stroke-width='5' stroke-linecap='round' stroke-linejoin='round'>" + body + '</svg>';
      this.setData({ src: 'data:image/svg+xml,' + encodeURIComponent(svg), width: Math.round(size * w / h) });
    }
  }
});
