import {createRequire} from 'node:module';
import {existsSync} from 'node:fs';
import {listen} from './server.mjs';
import assert from 'node:assert/strict';

export async function withBrowser(run,options=[],database=':memory:') {
  const {chromium} = createRequire(import.meta.url)('playwright');
  const executablePath = process.env.CHROME_PATH || [
    'C:/Program Files/Google/Chrome/Application/chrome.exe',
    'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe'
  ].find(existsSync);
  const browser = await chromium.launch({executablePath, headless:true});
  const errors=[];
  let app;
  try {
    app=await listen(database,options);
    const open=async (width=1280,height=840,context)=>{
      context ??= await browser.newContext({locale:'zh-CN',reducedMotion:'reduce'});
      const page=await context.newPage();
      page.on('pageerror',e=>{errors.push(e.message); console.error(e.stack);});
      page.setDefaultTimeout(6000);
      await page.setViewportSize({width,height});
      return page;
    };
    await run({open,url:app.url});
    assert.deepEqual(errors,[]);
  } finally {await browser.close();await app?.close();}
}
