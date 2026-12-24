// 打包试用网页：node tools/preview/build-try.mjs <输出目录>。口令由网址 ?k= 带进来，不写进文件。
import fs from 'node:fs'; import path from 'node:path'; import { HERE, MINI, walk, page } from './shell.mjs';
const OUT = process.argv[2]; fs.rmSync(OUT, { recursive: true, force: true }); fs.mkdirSync(OUT, { recursive: true });
const files = walk(MINI); files['utils/config.js'] = files['utils/config.js'].replace("trialKey: 'dev'", "trialKey: window.__KEY");
const extra = "window.__TRY=1;(()=>{const q=new URLSearchParams(location.search).get('k');if(q){localStorage.setItem('k',q);history.replaceState(0,'',location.pathname)}window.__KEY=localStorage.getItem('k')||''})();";
fs.writeFileSync(path.join(OUT, 'index.html'), page(files, { runtime: './runtime.js', extra }).replace('.fixed', '').replace('height:88px;padding-top:44px', 'height:88px;padding-top:44px;margin-top:-40px').replace("</style>", "#nav{z-index:41}</style>"));
fs.copyFileSync(path.join(HERE, 'runtime.js'), path.join(OUT, 'runtime.js')); fs.cpSync(path.join(MINI, 'images'), path.join(OUT, 'mini/images'), { recursive: true });
