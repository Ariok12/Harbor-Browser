package dev.harbor;

import android.content.Context;
import android.content.SharedPreferences;
import android.webkit.WebSettings;
import android.webkit.WebView;
import org.json.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;

/** Desktop mode, safe page-local reader/dark scripts, and strict versioned settings backup. */
final class BrowserTools {
 static final String DESKTOP_UA=
  "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

 static final int BACKUP_SCHEMA=1;
 static final int MAX_BACKUP_BYTES=256*1024;
 static final int MAX_BOOKMARKS=500;
 static final int MAX_TITLE_LEN=140;
 static final int MAX_CSS_BYTES=16*1024;
 private static final Pattern DNS_MODE_TOKEN=Pattern.compile("[a-z0-9_-]{1,32}");

 private BrowserTools(){}

 static void applyDesktop(WebView web,boolean desktop,String mobileUa){
  if(web==null)return;
  WebSettings s=web.getSettings();
  s.setUserAgentString(desktop?DESKTOP_UA:(mobileUa==null||mobileUa.isEmpty()?null:mobileUa));
  s.setUseWideViewPort(desktop);
  s.setLoadWithOverviewMode(desktop);
 }

 // Safe text-only reader overlay (no innerHTML from site DOM, zero external requests, non-destructive).
 static final String READER_JS=
  "(()=>{"+
  "if(typeof window.__harborReaderToggle!=='function'){"+
  "const ID='harbor-reader-overlay';"+
  "const SKIP='nav,aside,footer,header,form,script,style,noscript,button,select,textarea,iframe,svg';"+
  "const BLOCKS='h1,h2,h3,h4,p,li,blockquote,pre';"+
  "let prevDoc='',prevBody='',onKey=null;"+
  "function close(){"+
  "const el=document.getElementById(ID);if(el)el.remove();"+
  "if(document.documentElement)document.documentElement.style.overflow=prevDoc;"+
  "if(document.body)document.body.style.overflow=prevBody;"+
  "if(onKey){document.removeEventListener('keydown',onKey,true);onKey=null}"+
  "return false}"+
  "function txtLen(el){return el&&el.textContent?el.textContent.trim().length:0}"+
  "function pickRoot(){"+
  "let best=null,bestLen=0;"+
  "const arts=document.querySelectorAll('article');"+
  "for(const a of arts){const n=txtLen(a);if(n>bestLen){best=a;bestLen=n}}"+
  "if(best&&bestLen>=200)return best;"+
  "const mains=document.querySelectorAll('main,[role=main]');"+
  "for(const m of mains){const n=txtLen(m);if(n>bestLen){best=m;bestLen=n}}"+
  "if(best&&bestLen>=200)return best;"+
  "let bestScore=0;"+
  "const boxes=document.querySelectorAll('section,div');"+
  "for(const b of boxes){"+
  "if(b.closest&&b.closest(SKIP))continue;"+
  "const ps=b.querySelectorAll('p');if(!ps.length)continue;"+
  "let score=0;for(const p of ps){if(p.parentElement===b)score+=txtLen(p)+20;else score+=txtLen(p)*0.25}"+
  "if(score>bestScore){best=b;bestScore=score}}"+
  "return best||document.body}"+
  "window.__harborReaderToggle=function(){"+
  "try{"+
  "if(document.getElementById(ID)){close();return 'closed';}"+
  "if(!document.body)return 'empty';"+
  "const root=pickRoot();if(!root)return 'empty';"+
  "const h=root.querySelector('h1')||document.querySelector('h1');"+
  "const title=((h&&h.innerText)||document.title||location.hostname||'Article').trim().slice(0,220);"+
  "const raw=root.querySelectorAll(BLOCKS);"+
  "const items=[];let chars=0;"+
  "for(const n of raw){"+
  "if(items.length>=600)break;"+
  "if(n.closest&&n.closest('nav,aside,footer,script,style,noscript,form,button'))continue;"+
  "const tag=n.tagName.toLowerCase();"+
  "if(tag==='p'&&n.closest&&n.closest('li,blockquote'))continue;"+
  "const t=(n.innerText||'').replace(/[ \\t]+/g,' ').trim();"+
  "if(!t)continue;"+
  "if(tag==='h1'&&t===title)continue;"+
  "if(items.length&&items[items.length-1].t===t)continue;"+
  "items.push({tag,t});chars+=t.length}"+
  "if(chars<120)return 'empty';"+
  "const ov=document.createElement('div');ov.id=ID;"+
  "ov.setAttribute('role','dialog');ov.setAttribute('aria-label','Reader mode');"+
  "ov.style.cssText='position:fixed;inset:0;z-index:2147483647;background:#0b1624;color:#f2f7ff;overflow-y:auto;-webkit-overflow-scrolling:touch;box-sizing:border-box;font-family:Georgia,serif;line-height:1.7;font-size:18px;margin:0;padding:0';"+
  "const wrap=document.createElement('div');"+
  "wrap.style.cssText='max-width:680px;margin:0 auto;padding:20px 20px 64px;box-sizing:border-box';"+
  "const bar=document.createElement('div');"+
  "bar.style.cssText='display:flex;align-items:center;justify-content:space-between;gap:8px;margin-bottom:20px;font-family:sans-serif';"+
  "const lbl=document.createElement('span');lbl.textContent='Reader mode';"+
  "lbl.style.cssText='color:#acc0d7;font-size:13px;font-weight:600;letter-spacing:0.02em';"+
  "const ctrls=document.createElement('div');ctrls.style.cssText='display:flex;align-items:center;gap:8px';"+
  "let fs=18;"+
  "function mkBtn(text,bg,fg,bd){const b=document.createElement('button');b.type='button';b.textContent=text;"+
  "b.style.cssText='border:'+bd+';background:'+bg+';color:'+fg+';border-radius:10px;padding:7px 12px;font:600 13px sans-serif;cursor:pointer';return b}"+
  "const dec=mkBtn('A-','#16273a','#f2f7ff','1px solid #293d53');"+
  "const inc=mkBtn('A+','#16273a','#f2f7ff','1px solid #293d53');"+
  "const cls=mkBtn('Close','#69e7c5','#0b2331','0');"+
  "dec.onclick=()=>{fs=Math.max(14,fs-2);ov.style.fontSize=fs+'px'};"+
  "inc.onclick=()=>{fs=Math.min(26,fs+2);ov.style.fontSize=fs+'px'};"+
  "cls.onclick=close;"+
  "ctrls.appendChild(dec);ctrls.appendChild(inc);ctrls.appendChild(cls);"+
  "bar.appendChild(lbl);bar.appendChild(ctrls);wrap.appendChild(bar);"+
  "const ht=document.createElement('h1');ht.textContent=title;"+
  "ht.style.cssText='font-family:sans-serif;font-size:1.5em;line-height:1.25;color:#f2f7ff;margin:0 0 8px';"+
  "wrap.appendChild(ht);"+
  "if(location.hostname){const sub=document.createElement('div');sub.textContent=location.hostname;"+
  "sub.style.cssText='font-family:sans-serif;font-size:13px;color:#acc0d7;margin:0 0 22px;padding-bottom:14px;border-bottom:1px solid #293d53';"+
  "wrap.appendChild(sub)}"+
  "for(const it of items){"+
  "const tag=it.tag==='li'?'p':it.tag;"+
  "const el=document.createElement(tag);"+
  "el.textContent=it.tag==='li'?('\\u2022 '+it.t):it.t;"+
  "if(it.tag==='blockquote')el.style.cssText='margin:14px 0;padding:10px 14px;border-left:3px solid #69e7c5;background:#16273a;color:#acc0d7;border-radius:0 8px 8px 0';"+
  "else if(it.tag==='pre')el.style.cssText='margin:14px 0;padding:12px;background:#16273a;border:1px solid #293d53;border-radius:8px;overflow-x:auto;font:0.85em/1.5 monospace;color:#f2f7ff;white-space:pre-wrap;word-break:break-word';"+
  "else if(it.tag==='h1'||it.tag==='h2'||it.tag==='h3'||it.tag==='h4')el.style.cssText='font-family:sans-serif;color:#f2f7ff;margin:22px 0 10px;line-height:1.3';"+
  "else el.style.cssText='margin:0 0 15px;color:#f2f7ff;word-wrap:break-word';"+
  "wrap.appendChild(el)}"+
  "ov.appendChild(wrap);"+
  "prevDoc=document.documentElement?document.documentElement.style.overflow:'';"+
  "prevBody=document.body.style.overflow;"+
  "if(document.documentElement)document.documentElement.style.overflow='hidden';"+
  "document.body.style.overflow='hidden';"+
  "onKey=e=>{if(e.key==='Escape')close()};"+
  "document.addEventListener('keydown',onKey,true);"+
  "document.body.appendChild(ov);"+
  "return 'opened'"+
  "}catch(e){return 'empty'}}"+
  "}"+
  "return window.__harborReaderToggle();"+
  "})();";

 // Safe CSS filter dark mode (avoids deprecated WebSettingsCompat.setForceDark crashes).
 static final String DARK_CSS_JS=
  "(()=>{"+
  "if(typeof window.__harborDarkOff!=='function'){"+
  "window.__harborDarkOff=function(){try{const e=document.getElementById('harbor-dark-style');if(e)e.remove()}catch(x){}return false}}"+
  "if(typeof window.__harborDarkOn!=='function'){"+
  "window.__harborDarkOn=function(){try{"+
  "if(!document.documentElement)return false;"+
  "let s=document.getElementById('harbor-dark-style');"+
  "if(!s){s=document.createElement('style');s.id='harbor-dark-style';"+
  "(document.head||document.documentElement).appendChild(s)}"+
  "s.textContent='html{background:#fff!important;filter:invert(0.92) hue-rotate(180deg)!important}img,video,picture,canvas,svg{filter:invert(1) hue-rotate(180deg)!important}';"+
  "return true}catch(x){return false}}}"+
  "return window.__harborDarkOn();"+
  "})();";

 static final String DARK_CLEAR_JS=
  "(()=>{"+
  "if(typeof window.__harborDarkOff!=='function'){"+
  "window.__harborDarkOff=function(){try{const e=document.getElementById('harbor-dark-style');if(e)e.remove()}catch(x){}return false}}"+
  "return window.__harborDarkOff();"+
  "})();";

 static final class ImportResult {
  final List<String[]> bookmarks;
  final int settingsApplied,domainsApplied,exceptionsApplied,skippedBookmarks;
  ImportResult(List<String[]> bookmarks,int settingsApplied,int domainsApplied,int exceptionsApplied,int skippedBookmarks){
   this.bookmarks=bookmarks;
   this.settingsApplied=settingsApplied;
   this.domainsApplied=domainsApplied;
   this.exceptionsApplied=exceptionsApplied;
   this.skippedBookmarks=skippedBookmarks;
  }
  String summary(){
   String s="Imported "+bookmarks.size()+" bookmarks, "+settingsApplied+" settings, "+
    domainsApplied+" blocked domains, "+exceptionsApplied+" exceptions";
   if(skippedBookmarks>0)s+=" ("+skippedBookmarks+" skipped)";
   return s;
  }
 }

 // Exports allowlisted settings and HTTPS bookmarks only. Never exports cookies, history, passwords, or download URLs/tokens.
 static String exportBackupJson(Context ctx,List<String[]> bookmarks,SharedPreferences mainSettings,
  SharedPreferences networkPrefs,SharedPreferences dlPrefs){
  try{
   JSONObject root=new JSONObject();
   root.put("schema",BACKUP_SCHEMA);
   JSONArray bms=new JSONArray();
   if(bookmarks!=null){
    for(String[] pair:bookmarks){
     if(bms.length()>=MAX_BOOKMARKS)break;
     if(pair==null||pair.length<2)continue;
     String url=pair[1]==null?"":pair[1].trim();
     if(!Transfer.safePage(url))continue;
     String title=cleanTitle(pair[0]);
     JSONArray item=new JSONArray();
     item.put(title);
     item.put(url);
     bms.put(item);
    }
   }
   root.put("bookmarks",bms);
   if(mainSettings!=null){
    root.put("engine",clamp(mainSettings.getInt("engine",0),0,2));
    root.put("large",mainSettings.getBoolean("large",false));
    root.put("simultaneous",clamp(mainSettings.getInt("simultaneous",1),1,4));
    root.put("threads",clamp(mainSettings.getInt("threads",0),0,8));
    root.put("block",mainSettings.getBoolean("block",true));
    root.put("strict",mainSettings.getBoolean("strict",true));
    root.put("custom_domains",sortedArray(readDomainSet(mainSettings,"custom")));
    root.put("exceptions",sortedArray(readDomainSet(mainSettings,"exceptions")));
   }
   if(ctx!=null){
    root.put("daily",Updates.automatic(ctx));
    root.put("custom_css",safeCssValue(PrivacyTools.customCss(ctx)));
    root.put("consent_hide",PrivacyTools.hideConsent(ctx));
    root.put("clear_on_exit",PrivacyTools.clearOnExit(ctx));
    root.put("https_only",PrivacyTools.httpsOnly(ctx));
   }
   if(networkPrefs!=null){
    int m=0;
    try{m=networkPrefs.getInt("dns_mode",0);}catch(ClassCastException ignored){}
    root.put("dns_mode",clamp(m,0,Doh.MODE_CUSTOM));
    String dnsUrl=Doh.validateUrl(networkPrefs.getString("dns_custom_url",""));
    root.put("dns_custom_url",dnsUrl);
   }
   if(dlPrefs!=null){
    root.put("wifi_only",dlPrefs.getBoolean("wifi_only",false));
    root.put("speed_kbps",validSpeedLimit(dlPrefs.getInt("speed_limit_kbps",0)));
   }
   return root.toString(2);
  }catch(JSONException e){
   throw new IllegalStateException("Could not create backup",e);
  }
 }

 static ImportResult importBackupJson(String json,Context ctx,SharedPreferences mainSettings,
  SharedPreferences networkPrefs,SharedPreferences dlPrefs){
  if(json==null||json.trim().isEmpty())throw new IllegalArgumentException("Backup file is empty");
  if(json.getBytes(StandardCharsets.UTF_8).length>MAX_BACKUP_BYTES)
   throw new IllegalArgumentException("Backup exceeds 256 KB limit");
  JSONObject root;
  try{
   root=new JSONObject(json);
  }catch(JSONException e){
   throw new IllegalArgumentException("Invalid JSON backup");
  }
  Integer schema=root.has("schema")?asInt(root.opt("schema")):null;
  if(schema==null||schema!=BACKUP_SCHEMA)
   throw new IllegalArgumentException("Unsupported backup schema");

  List<String[]> bookmarks=new ArrayList<>();
  int skippedBookmarks=0;
  if(root.has("bookmarks")){
   Object raw=root.opt("bookmarks");
   if(!(raw instanceof JSONArray))throw new IllegalArgumentException("Invalid bookmarks format");
   JSONArray arr=(JSONArray)raw;
   for(int i=0;i<arr.length();i++){
    if(bookmarks.size()>=MAX_BOOKMARKS){skippedBookmarks+=arr.length()-i;break;}
    JSONArray pair=arr.optJSONArray(i);
    if(pair==null||pair.length()<2){skippedBookmarks++;continue;}
    Object tObj=pair.opt(0),uObj=pair.opt(1);
    if(!(uObj instanceof String)){skippedBookmarks++;continue;}
    String url=((String)uObj).trim();
    if(!Transfer.safePage(url)){skippedBookmarks++;continue;}
    String title=tObj instanceof String?cleanTitle((String)tObj):"";
    bookmarks.add(new String[]{title,url});
   }
  }

  // Validate all settings in memory before mutating any SharedPreferences.
  Integer engine=optBoundedInt(root,"engine",0,2);
  Boolean large=optBool(root,"large");
  Integer simultaneous=optBoundedInt(root,"simultaneous",1,4);
  Integer threads=optBoundedInt(root,"threads",0,8);
  Boolean block=optBool(root,"block");
  Boolean strict=optBool(root,"strict");
  Boolean daily=optBool(root,"daily");
  Boolean wifiOnly=optBool(root,"wifi_only");
  Integer speedKbps=null;
  if(root.has("speed_kbps")){
   Integer v=asInt(root.opt("speed_kbps"));
   if(v==null||!isSpeedPreset(v))throw new IllegalArgumentException("Invalid speed_kbps value");
   speedKbps=v;
  }
  Set<String> customDomains=root.has("custom_domains")?parseDomainArray(root.opt("custom_domains")):null;
  Set<String> exceptions=root.has("exceptions")?parseDomainArray(root.opt("exceptions")):null;

  String customCss=null;
  if(root.has("custom_css")){
   Object v=root.opt("custom_css");
   if(!(v instanceof String))throw new IllegalArgumentException("Invalid custom_css");
   String css=(String)v;
   if(css.getBytes(StandardCharsets.UTF_8).length>MAX_CSS_BYTES)
    throw new IllegalArgumentException("custom_css is too large");
   List<String> selectors=PrivacyTools.validateSelectors(css);
   customCss=selectors.isEmpty()?"":String.join("\n",selectors);
  }
  Boolean consentHide=optBool(root,"consent_hide");
  Boolean clearOnExit=optBool(root,"clear_on_exit");
  Boolean httpsOnly=optBool(root,"https_only");

  Integer dnsMode=null;
  if(root.has("dns_mode")){
   Integer asNum=asInt(root.opt("dns_mode"));
   if(asNum==null||asNum<0||asNum>Doh.MODE_CUSTOM)throw new IllegalArgumentException("Invalid dns_mode");
   dnsMode=asNum;
  }
  String dnsCustomUrl=null;
  if(root.has("dns_custom_url")){
   Object v=root.opt("dns_custom_url");
   if(!(v instanceof String))throw new IllegalArgumentException("Invalid dns_custom_url");
   String u=((String)v).trim();
   if(!u.isEmpty()){
    String valid=Doh.validateUrl(u);
    if(valid.isEmpty())throw new IllegalArgumentException("dns_custom_url must be a valid HTTPS DoH URL");
    u=valid;
   }
   dnsCustomUrl=u;
  }

  // Unknown keys are intentionally ignored.
  int applied=0;
  if(mainSettings!=null){
   SharedPreferences.Editor ed=mainSettings.edit();
   boolean dirty=false;
   if(engine!=null){ed.putInt("engine",engine);applied++;dirty=true;}
   if(large!=null){ed.putBoolean("large",large);applied++;dirty=true;}
   if(simultaneous!=null){ed.putInt("simultaneous",simultaneous);applied++;dirty=true;}
   if(threads!=null){ed.putInt("threads",threads);applied++;dirty=true;}
   if(block!=null){ed.putBoolean("block",block);applied++;dirty=true;}
   if(strict!=null){ed.putBoolean("strict",strict);applied++;dirty=true;}
   if(customDomains!=null){ed.putStringSet("custom",customDomains);dirty=true;}
   if(exceptions!=null){ed.putStringSet("exceptions",exceptions);dirty=true;}
   if(dirty)ed.apply();
  }
  if(ctx!=null){
   if(daily!=null){Updates.setAutomatic(ctx,daily);applied++;}
   if(customCss!=null){PrivacyTools.setCustomCss(ctx,customCss);applied++;}
   if(consentHide!=null){PrivacyTools.setHideConsent(ctx,consentHide);applied++;}
   if(clearOnExit!=null){PrivacyTools.setClearOnExit(ctx,clearOnExit);applied++;}
   if(httpsOnly!=null){PrivacyTools.setHttpsOnly(ctx,httpsOnly);applied++;}
  }
  if(networkPrefs!=null&&(dnsMode!=null||dnsCustomUrl!=null)){
   SharedPreferences.Editor ed=networkPrefs.edit();
   if(dnsMode!=null){ed.putInt("dns_mode",dnsMode);applied++;}
   if(dnsCustomUrl!=null){ed.putString("dns_custom_url",dnsCustomUrl);applied++;}
   ed.apply();
  }
  if(dlPrefs!=null&&(wifiOnly!=null||speedKbps!=null)){
   SharedPreferences.Editor ed=dlPrefs.edit();
   if(wifiOnly!=null){ed.putBoolean("wifi_only",wifiOnly);applied++;}
   if(speedKbps!=null){ed.putInt("speed_limit_kbps",speedKbps);applied++;}
   ed.apply();
  }
  return new ImportResult(
   bookmarks,
   applied,
   customDomains==null?0:customDomains.size(),
   exceptions==null?0:exceptions.size(),
   skippedBookmarks
  );
 }

 private static Set<String> readDomainSet(SharedPreferences sp,String key){
  Set<String> raw=sp.getStringSet(key,Collections.emptySet());
  if(raw==null||raw.isEmpty())return Collections.emptySet();
  try{
   return Protection.parse(String.join("\n",new TreeSet<>(raw)));
  }catch(IllegalArgumentException ignored){
   return Collections.emptySet();
  }
 }
 private static Set<String> parseDomainArray(Object raw){
  if(!(raw instanceof JSONArray))throw new IllegalArgumentException("Domains must be a JSON array");
  JSONArray arr=(JSONArray)raw;
  if(arr.length()>500)throw new IllegalArgumentException("Use up to 500 domains");
  StringBuilder sb=new StringBuilder();
  for(int i=0;i<arr.length();i++){
   Object item=arr.opt(i);
   if(!(item instanceof String))throw new IllegalArgumentException("Domain entries must be strings");
   String d=((String)item).trim();
   if(d.isEmpty())continue;
   if(sb.length()>0)sb.append('\n');
   sb.append(d);
  }
  return Protection.parse(sb.toString());
 }
 private static JSONArray sortedArray(Set<String> values){
  JSONArray arr=new JSONArray();
  for(String v:new TreeSet<>(values))arr.put(v);
  return arr;
 }
 private static String cleanTitle(String raw){
  if(raw==null)return "";
  String s=raw.replace('\n',' ').replace('\r',' ').trim();
  return s.length()>MAX_TITLE_LEN?s.substring(0,MAX_TITLE_LEN):s;
 }
 private static String safeOptionalHttps(String url){
  if(url==null)return "";
  String s=url.trim();
  return Transfer.safePage(s)?s:"";
 }
 private static String safeCssValue(String raw){
  if(raw==null||raw.isEmpty())return "";
  return raw.getBytes(StandardCharsets.UTF_8).length>MAX_CSS_BYTES?"":raw;
 }
 private static int clamp(int v,int min,int max){return Math.max(min,Math.min(max,v));}
 private static int validSpeedLimit(int kbps){return isSpeedPreset(kbps)?kbps:0;}
 private static boolean isSpeedPreset(int kbps){
  for(int p:DownloadPrefs.SPEED_LIMITS)if(p==kbps)return true;
  return false;
 }
 private static Integer asInt(Object v){
  if(v instanceof Integer)return (Integer)v;
  if(v instanceof Long){
   long l=(Long)v;
   if(l>=Integer.MIN_VALUE&&l<=Integer.MAX_VALUE)return (int)l;
  }
  return null;
 }
 private static Integer optBoundedInt(JSONObject root,String key,int min,int max){
  if(!root.has(key))return null;
  Integer v=asInt(root.opt(key));
  if(v==null||v<min||v>max)throw new IllegalArgumentException("Invalid "+key);
  return v;
 }
 private static Boolean optBool(JSONObject root,String key){
  if(!root.has(key))return null;
  Object v=root.opt(key);
  if(v instanceof Boolean)return (Boolean)v;
  throw new IllegalArgumentException("Invalid "+key);
 }
}
