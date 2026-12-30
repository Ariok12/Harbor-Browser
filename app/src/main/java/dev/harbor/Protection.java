package dev.harbor;

import java.util.*;

final class Protection {
 static Set<String> parse(String raw){
  Set<String> domains=new TreeSet<>();
  for(String line:raw.toLowerCase(Locale.ROOT).split("[,\\s]+")){
   if(line.isEmpty())continue;
   if(!Feed.DOMAIN.matcher(line).matches()||line.length()>253||line.contains(".-")||
      line.contains("-.")||line.startsWith("-")||line.endsWith("-")||line.matches("[0-9.]+"))
    throw new IllegalArgumentException("Enter domain names only, such as ads.example.org");
   domains.add(line);
   if(domains.size()>500)throw new IllegalArgumentException("Use up to 500 domains");
  }
  return domains;
 }
 static boolean matches(Set<String> rules,String host){
  if(host==null||rules.isEmpty())return false;
  host=host.toLowerCase(Locale.ROOT);
  if(host.endsWith("."))host=host.substring(0,host.length()-1);
  while(host.contains(".")){
   if(rules.contains(host))return true;
   host=host.substring(host.indexOf('.')+1);
  }
  return false;
 }
 // No Java bridge. The page-local observer restores removed rules and handles late overlays.
 static final String YT_PRUNE=
  "(()=>{"+
  "try{"+
  "if(!/(^|\\.)(youtube\\.com|youtube-nocookie\\.com)$/i.test(location.hostname))return;"+
  "if(window.__harborYtPrune)return;window.__harborYtPrune=true;"+
  "const KEYS=['adPlacements','playerAds','adSlots','adBreakHeartbeatParams','adBreakParams'];"+
  "function hasAdKey(s){if(typeof s!=='string')return false;for(let i=0;i<KEYS.length;i++){if(s.indexOf(KEYS[i])!==-1)return true}return false}"+
  "function strip(o){if(!o||typeof o!=='object')return;for(let i=0;i<KEYS.length;i++){const k=KEYS[i];if(Object.prototype.hasOwnProperty.call(o,k)){try{delete o[k]}catch(e){}}}}"+
  "function prune(o,nested){"+
  "if(!o||typeof o!=='object')return o;"+
  "if(Array.isArray(o)){"+
  "for(let i=0;i<o.length;i++){const item=o[i];if(item&&typeof item==='object'){strip(item);if(!nested&&item.playerResponse&&typeof item.playerResponse==='object')prune(item.playerResponse,true)}}"+
  "return o}"+
  "strip(o);"+
  "if(!nested&&o.playerResponse&&typeof o.playerResponse==='object')prune(o.playerResponse,true);"+
  "return o}"+
  "let ytInit=window.ytInitialPlayerResponse;"+
  "if(ytInit&&typeof ytInit==='object'&&window.__harborStrictYt!==false)prune(ytInit);"+
  "try{const desc=Object.getOwnPropertyDescriptor(window,'ytInitialPlayerResponse');"+
  "if(!desc||desc.configurable){"+
  "Object.defineProperty(window,'ytInitialPlayerResponse',{configurable:true,enumerable:true,"+
  "get(){return ytInit},"+
  "set(v){if(v&&typeof v==='object'&&window.__harborStrictYt!==false){try{prune(v)}catch(e){}}ytInit=v}})"+
  "}}catch(e){}"+
  "const origParse=JSON.parse;"+
  "if(typeof origParse==='function'){"+
  "JSON.parse=function(text,reviver){"+
  "const res=origParse.apply(this,arguments);"+
  "if(window.__harborStrictYt!==false&&typeof text==='string'&&hasAdKey(text)){try{prune(res)}catch(e){}}"+
  "return res}}"+
  "const origFetch=window.fetch;"+
  "if(typeof origFetch==='function'){"+
  "window.fetch=function(input,init){"+
  "let url='';"+
  "try{if(typeof input==='string')url=input;else if(input&&typeof input.url==='string')url=input.url;else if(input&&typeof input.href==='string')url=input.href}catch(e){}"+
  "const p=origFetch.apply(this,arguments);"+
  "if(window.__harborStrictYt===false||!/\\/youtubei\\/v1\\/(?:player|next)(?:[/?#]|$)/i.test(url)||/\\/ad_break/i.test(url))return p;"+
  "return p.then(async res=>{"+
  "try{"+
  "if(window.__harborStrictYt===false||!res||typeof res.clone!=='function')return res;"+
  "const ct=(res.headers&&typeof res.headers.get==='function'&&res.headers.get('content-type'))||'';"+
  "if(ct.toLowerCase().indexOf('application/json')===-1)return res;"+
  "const text=await res.clone().text();"+
  "if(!hasAdKey(text))return res;"+
  "const data=origParse(text);"+
  "prune(data);"+
  "const headers=new Headers(res.headers);"+
  "headers.delete('content-length');headers.delete('content-encoding');"+
  "return new Response(JSON.stringify(data),{status:res.status,statusText:res.statusText,headers})"+
  "}catch(e){return res}"+
  "})}"+
  "}"+
  "}catch(e){}"+
  "})();";
 static final String CLEAR="(()=>{window.__harborStrictYt=false;if(typeof window.__harborUndo==='function')window.__harborUndo()})();";
 static final String STRICT=CLEAR+
  "(()=>{if(!document.documentElement)return;"+
  "window.__harborStrictYt=true;"+
  "let active=true,scheduled=false;const style=document.createElement('style');"+
  "style.id='harbor-filter-style';"+
  "const css=\"ins.adsbygoogle,[data-ad-slot],[data-ad-client],[data-ad-unit],[id^=google_ads_iframe_],"+
  "[id^=div-gpt-ad],.ad-banner,.ad-container,.ad-slot,.advertisement,.ad-interstitial,.popup-ad,"+
  "[data-ad-overlay],iframe[src*='doubleclick.net'],iframe[src*='googlesyndication.com'],"+
  ".ytp-ad-overlay-container,.ytp-ad-text-overlay,.ytp-ad-message-container,"+
  "ytd-ad-slot-renderer,ytd-in-feed-ad-layout-renderer,ytd-banner-promo-renderer,"+
  "ytd-promoted-sparkles-web-renderer,ytd-display-ad-renderer,"+
  "ytd-player-legacy-desktop-watch-ads-renderer,"+
  "ytm-promoted-sparkles-web-renderer,ytm-companion-ad-renderer,"+
  ".watchpageAd,.middleVideoAdContainer,.adsRemoveButtonWrapper,"+
  ".mgp_outstream-ad,.mgp_outstreamPlayer,#relatedOutstreamPlayer,.relatedOutstream{display:none!important}\";"+
  "function repair(){scheduled=false;if(!active||!document.documentElement)return;"+
  "if(style.textContent!==css)style.textContent=css;"+
  "if(!style.isConnected)(document.head||document.documentElement).appendChild(style)}repair();"+
  "const watch=new MutationObserver(()=>{if(!scheduled&&(!style.isConnected||style.textContent!==css)){scheduled=true;setTimeout(repair,80)}});"+
  "watch.observe(document.documentElement,{childList:true,subtree:true,characterData:true});"+
  "const prior=window.open;const block=()=>null;window.open=block;"+
  "function link(e){if(!e.isTrusted||e.defaultPrevented||e.button!==0)return;"+
  "let a=e.target.closest&&e.target.closest('a[target]');"+
  "if(a&&a.target.toLowerCase()==='_blank'&&a.protocol==='https:'){"+
  "a.target='_self';setTimeout(()=>{if(a.target==='_self')a.target='_blank'},0)}}"+
  "document.addEventListener('click',link,true);"+
  "let adTimer=null,adVideo=null,priorMuted=false,lastSeekAt=-Infinity,seekMap=new WeakMap();"+
  "function canSeek(v){const src=v.currentSrc||'';let e=seekMap.get(v);if(!e||e.src!==src){e={src,n:0};seekMap.set(v,e);}if(e.n>=3)return false;e.n++;return true}"+
  "function restoreMute(){if(adVideo){try{adVideo.muted=priorMuted}catch(e){}adVideo=null}}"+
  "function vis(el){return el&&!el.disabled&&(el.offsetParent!==null||(el.getClientRects&&el.getClientRects().length>0))}"+
  "if(/(^|\\.)(youtube\\.com|youtube-nocookie\\.com)$/i.test(location.hostname)){"+
  "adTimer=setInterval(()=>{if(!active)return;try{"+
  "const close=document.querySelector('.ytp-ad-overlay-close-button');"+
  "if(close&&close.click)close.click();"+
  "const player=document.querySelector('.html5-video-player');"+
  "const adOn=!!(player&&(player.classList.contains('ad-showing')||player.classList.contains('ad-interrupting')));"+
  "if(adOn){"+
  "const btns=document.querySelectorAll(\".ytp-skip-ad-button,.ytp-ad-skip-button,.ytp-ad-skip-button-modern,.ytp-ad-skip-button-slot button,button[aria-label*='Skip ad' i]\");"+
  "for(const b of btns){if(vis(b)){try{b.click()}catch(e){}}}"+
  "const v=player.querySelector('video');"+
  "if(v){if(adVideo!==v){restoreMute();adVideo=v;priorMuted=v.muted}v.muted=true;"+
  "const now=Date.now();"+
  "if(!v.seeking&&v.readyState>=2&&isFinite(v.duration)&&v.duration>0&&v.duration<=180&&v.currentTime<v.duration-0.1&&now-lastSeekAt>=1000&&canSeek(v)){lastSeekAt=now;v.currentTime=v.duration}}"+
  "}else{restoreMute()}"+
  "}catch(e){}},400)}else{"+
  "const SKIP_SEL=\".mgp_adRollSkipButton,[class*='adRollSkip' i],[class*='ad-roll-skip' i],.videoAdUiSkipButton,.vast-skip-button,.ima-skip-container button,.mgp_adSkip,.adSkip,[class*='skip-ad' i],[class*='ad-skip' i],[class*='skipAd' i],[id*='skip-ad' i],[id*='ad-skip' i],[data-testid*='skip-ad' i]\";"+
  "const AD_BOX=\".ima-ad-container,.videoAdUi,.vast-ad-playing,.mgp_outstream-ad,[data-is-ad='true'],[class*='preroll-ad' i]\";"+
  "const SKIP_RE=/^skip\\s+ad(s|vert(isement)?)?$/i;"+
  "adTimer=setInterval(()=>{if(!active)return;try{"+
  "const seen=new Set();"+
  "for(const b of document.querySelectorAll(SKIP_SEL)){if(vis(b)&&!seen.has(b)){seen.add(b);try{b.click()}catch(e){}}}"+
  "for(const b of document.querySelectorAll('button,[role=button]')){if(seen.has(b)||!vis(b))continue;"+
  "const t=((b.getAttribute&&b.getAttribute('aria-label'))||b.textContent||'').trim();"+
  "if(SKIP_RE.test(t)){seen.add(b);try{b.click()}catch(e){}}}"+
  "let activeAd=null;"+
  "for(const v of document.querySelectorAll('video')){if(v.closest&&v.closest(AD_BOX)){activeAd=v;break}}"+
  "if(activeAd){if(adVideo!==activeAd){restoreMute();adVideo=activeAd;priorMuted=activeAd.muted}activeAd.muted=true;"+
  "const now=Date.now();"+
  "if(!activeAd.seeking&&activeAd.readyState>=2&&isFinite(activeAd.duration)&&activeAd.duration>0&&activeAd.duration<=90&&activeAd.currentTime<activeAd.duration-0.1&&now-lastSeekAt>=1000&&canSeek(activeAd)){lastSeekAt=now;activeAd.currentTime=activeAd.duration}}"+
  "else{restoreMute()}"+
  "}catch(e){}},400)}"+
  "window.__harborUndo=()=>{active=false;if(adTimer!==null){clearInterval(adTimer);adTimer=null}lastSeekAt=-Infinity;restoreMute();watch.disconnect();style.remove();"+
  "if(window.open===block)window.open=prior;document.removeEventListener('click',link,true);delete window.__harborUndo}"+
  "})();";
}
