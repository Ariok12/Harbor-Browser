package dev.harbor;

import android.net.Uri;
import android.os.SystemClock;
import android.webkit.WebView;
import androidx.webkit.WebMessageCompat;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;
import org.json.JSONArray;
import java.util.Collections;
import java.util.Set;

/** Untrusted, read-only discovery hints. A message never starts a download. */
final class PlayerMonitor {
 interface Listener {
  void report(String url,String kind,long durationMs,boolean playing,boolean protectedSource);
 }
 private static final String NAME="harborPlaybackHints";
 private static final String SCRIPT=
  "(()=>{if(location.protocol!=='https:')return;"+
  "const port=window."+NAME+";if(!port||typeof port.postMessage!=='function')return;"+
  "const send=port.postMessage.bind(port),encode=JSON.stringify,seen=new Map();"+
  "let used=0,reset=Date.now();"+
  "function emit(u,k,d=0,on=false,locked=false){try{"+
  "if(typeof u!=='string'||u.length>8192||(!u.startsWith('https://')&&!u.startsWith('blob:')))return;"+
  "const now=Date.now();if(now-reset>10000){reset=now;used=0;}if(used>=(k==='HLS'?160:120))return;"+
  "const stamp=k+'|'+d+'|'+on+'|'+locked;"+
  "if(seen.get(u)===stamp)return;if(seen.size>=160)seen.delete(seen.keys().next().value);"+
  "seen.set(u,stamp);used++;send(encode([u,k,d,on,locked]));}catch(_){}}"+
  "function type(m,u){m=(m||'').split(';')[0].trim().toLowerCase();"+
  "if(m.includes('mpegurl')||/\\.m3u8(?:[?#]|$)/i.test(u))return 'HLS';"+
  "if(m==='video/mp2t'||m.includes('iso.segment')||/\\.(?:ts|m4s)(?:[?#]|$)/i.test(u))return '';"+
  "return m.startsWith('video/')?'Video':m.startsWith('audio/')?'Audio':'';}"+
  "function looksPlaylist(t){return typeof t==='string'&&t.replace(/^\\uFEFF/,'').trimStart().startsWith('#EXTM3U');}"+
  "const skipExt=/\\.(?:html?|js|css|json|png|jpg|jpeg|webp|gif|svg|woff2?|ico|ts|m4s|mp4|webm|aac|mp3|m4a|opus|flac|ogg|wav|vtt|srt|xml|mpd|cmfv|cmfa|fmp4|key)(?:[?#]|$)/i;"+
  "const maybeHls=/m3u8|m3u|master|playlist|manifest|index|hls/i;"+
  "const encrypted=new WeakSet();"+
  "function media(e){try{const p=e.target;if(!(p instanceof HTMLMediaElement))return;"+
  "if(e.type==='emptied'){encrypted.delete(p);return;}if(e.type==='encrypted')encrypted.add(p);"+
  "const u=p.currentSrc||p.src;if(!u)return;const child=Array.from(p.querySelectorAll('source')).find(s=>s.src===u);"+
  "const k=u.startsWith('blob:')?'Blob':type(child&&child.type,u)||(p.tagName==='AUDIO'?'Audio':'Video');"+
  "const ms=Number.isFinite(p.duration)&&p.duration>0?Math.round(p.duration*1000):0;"+
  "emit(u,k,ms,!p.paused&&!p.ended,!!p.mediaKeys||encrypted.has(p));}catch(_){}}"+
  "for(const e of ['loadedmetadata','loadeddata','canplay','durationchange','play','playing','pause','ended','encrypted','emptied'])"+
  "document.addEventListener(e,media,true);"+
  "function sniffFetch(r){try{const u=r.url,m=r.headers.get('content-type');if(!u)return;"+
  "const k=type(m,u);if(k){emit(u,k);return;}"+
  "if(!r.ok||r.status!==200||r.type==='opaque'||r.type==='opaqueredirect'||!u.startsWith('https://')||skipExt.test(u)||r.headers.has('content-range'))return;"+
  "const cl=r.headers.get('content-length');const len=cl===null?NaN:Number(cl);"+
  "if(Number.isFinite(len)&&(len===0||len>524288))return;"+
  "const mt=(m||'').split(';')[0].trim().toLowerCase();"+
  "if(mt.startsWith('video/')||mt.startsWith('audio/')||mt.startsWith('image/')||mt.startsWith('font/')||mt.startsWith('multipart/')||mt.includes('iso.segment')||mt==='text/event-stream'||mt==='text/html'||mt==='text/javascript'||mt==='application/javascript'||mt==='application/json'||mt==='application/xml'||mt==='text/xml'||mt==='text/vtt'||mt==='application/dash+xml'||mt==='application/octet-stream')return;"+
  "if(!(maybeHls.test(u)||(mt==='text/plain'&&Number.isFinite(len)&&len>0&&len<=524288)))return;"+
  "if(r.bodyUsed||typeof r.clone!=='function')return;"+
  "const copy=r.clone();"+
  "if(copy.body&&typeof copy.body.getReader==='function'&&typeof TextDecoder==='function'){"+
  "const rd=copy.body.getReader();"+
  "const kill=()=>{try{rd.cancel().catch(()=>{});}catch(_){}};"+
  "const timer=setTimeout(kill,1500);"+
  "rd.read().then(res=>{clearTimeout(timer);try{if(res&&res.value){const txt=new TextDecoder('utf-8').decode(res.value.subarray(0,64));if(looksPlaylist(txt))emit(u,'HLS');}}catch(_){}kill();},()=>{clearTimeout(timer);kill();});"+
  "}}catch(_){}}"+
  "try{const original=window.fetch;if(original)window.fetch=function(){const method=((arguments[1]&&arguments[1].method)||(arguments[0]&&arguments[0].method)||'GET').toUpperCase();const request=original.apply(this,arguments);"+
  "if(method==='GET')request.then(sniffFetch,()=>{});return request;};}catch(_){}"+
  "try{const proto=XMLHttpRequest.prototype,original=proto.send;"+
  "function loaded(){try{const u=this.responseURL,m=this.getResponseHeader('content-type');if(!u||this.status!==200)return;"+
  "const k=type(m,u);if(k){emit(u,k);return;}"+
  "if((this.responseType===''||this.responseType==='text')&&!skipExt.test(u)){"+
  "const mt=(m||'').split(';')[0].trim().toLowerCase();"+
  "const cl=Number(this.getResponseHeader('content-length'));"+
  "if((mt===''||mt==='text/plain')&&!(Number.isFinite(cl)&&cl>524288)&&!String(m||'').toLowerCase().includes('x-user-defined')){"+
  "const t=this.responseText;if(typeof t==='string'&&looksPlaylist(t.slice(0,64)))emit(u,'HLS');}}}catch(_){}}"+
  "proto.send=function(){try{this.addEventListener('load',loaded,{once:true});}catch(_){}return original.apply(this,arguments);};}catch(_){}"+
  "})();";

 @android.annotation.SuppressLint("RequiresFeature")
 static void install(WebView web,Listener listener){
  try{
   if(!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)||
      !WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER))return;
   // WebKit has no rule for all HTTPS hosts and ports. Gate each frame here too.
   Set<String> origins=Collections.singleton("*");
   long[] rate={0,0};
   WebViewCompat.addWebMessageListener(web,NAME,origins,(view,msg,origin,main,reply)->{
    if(view!=web||origin==null||!"https".equals(origin.getScheme())||origin.getHost()==null)return;
    long now=SystemClock.elapsedRealtime();
    if(now-rate[0]>10000){rate[0]=now;rate[1]=0;}
    if(++rate[1]>160||msg.getType()!=WebMessageCompat.TYPE_STRING)return;
    String raw=msg.getData();
    if(raw==null||raw.length()>10000)return;
    try{
     JSONArray row=new JSONArray(raw);
     if(row.length()!=5)return;
     String url=row.getString(0),kind=row.getString(1);
     if(!"HLS".equals(kind)&&rate[1]>120)return;
     if(url.length()>8192||url.indexOf('\n')!=-1||url.indexOf('\r')!=-1)return;
     if("Blob".equals(kind)){
      if(!url.startsWith("blob:"))return;
     }else{
      if(!"HLS".equals(kind)&&!"Video".equals(kind)&&!"Audio".equals(kind))return;
      Uri uri=Uri.parse(url);
      if(!url.startsWith("https://")||uri.getHost()==null||uri.getUserInfo()!=null)return;
     }
     long ms=row.getLong(2);
     if(ms<0||ms>31536000000L)ms=0;
     listener.report(url,kind,ms,row.getBoolean(3),row.getBoolean(4));
    }catch(Exception ignored){/* malformed page hint or detached tab */}
   });
   try{WebViewCompat.addDocumentStartJavaScript(web,SCRIPT,origins);}
   catch(RuntimeException unsupported){WebViewCompat.removeWebMessageListener(web,NAME);}
  }catch(RuntimeException ignored){/* Existing WebView request and DOM discovery remain active. */}
 }
}
