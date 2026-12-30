package dev.harbor;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.*;
import java.util.regex.Pattern;

/** Privacy preferences, safe user/consent CSS scripts, and per-tab blocked hostname log. */
final class PrivacyTools {
 static final String PREFS="privacy_tools";
 private static final String KEY_CLEAR_ON_EXIT="clear_on_exit";
 private static final String KEY_HTTPS_ONLY="https_only";
 private static final String KEY_HIDE_CONSENT="hide_consent";
 private static final String KEY_CUSTOM_CSS="custom_css";

 static final int MAX_SELECTORS=100;
 static final int MAX_SELECTOR_LEN=200;
 static final int MAX_BLOCKED_HOSTS=50;

 private static final Pattern FORBIDDEN_FUNC=Pattern.compile("(?i)(?:url|expression)\\s*\\(");
 private static final Pattern IPV4_OR_HOST=Pattern.compile("[a-z0-9](?:[a-z0-9.-]*[a-z0-9])?");
 private static final Pattern IPV6_HOST=Pattern.compile("\\[[0-9a-f:]+\\]");

 private static final String USER_STYLE_ID="harbor-user-css";
 private static final String CONSENT_STYLE_ID="harbor-consent-css";

 private static final String CONSENT_CSS=
  "#onetrust-banner-sdk,.fc-consent-root,#CybotCookiebotDialog,#CybotCookiebotDialogBodyUnderlay,"+
  ".cc-window,.cookie-banner,.cookie-notice,#cookie-notice,#cookie-law-info-bar,"+
  ".cookie-consent-banner,#truste-consent-track,.qc-cmp2-container,#didomi-popup,.osano-cm-window,"+
  "[id*=\"cookie-consent\" i],[id*=\"cookie-banner\" i],[class*=\"cookie-consent\" i],"+
  "[class*=\"cookie-banner\" i],[aria-label*=\"cookie consent\" i]{display:none!important}";

 static final String CONSENT_CLEAR_SCRIPT=
  "(()=>{try{const e=document.getElementById('"+CONSENT_STYLE_ID+"');if(e)e.remove()}catch(x){}})();";

 static final String CONSENT_CSS_SCRIPT=
  "(()=>{try{if(!document.documentElement)return;"+
  "let s=document.getElementById('"+CONSENT_STYLE_ID+"');"+
  "if(!s){s=document.createElement('style');s.id='"+CONSENT_STYLE_ID+"';"+
  "(document.head||document.documentElement).appendChild(s)}"+
  "s.textContent="+jsString(CONSENT_CSS)+";}catch(x){}})();";

 private static final String CUSTOM_CSS_CLEAR_SCRIPT=
  "(()=>{try{const e=document.getElementById('"+USER_STYLE_ID+"');if(e)e.remove()}catch(x){}})();";

 private PrivacyTools(){}

 private static SharedPreferences prefs(Context c){
  return c.getSharedPreferences(PREFS,Context.MODE_PRIVATE);
 }

 static boolean clearOnExit(Context c){return prefs(c).getBoolean(KEY_CLEAR_ON_EXIT,false);}
 static void setClearOnExit(Context c,boolean v){prefs(c).edit().putBoolean(KEY_CLEAR_ON_EXIT,v).apply();}

 static boolean httpsOnly(Context c){return prefs(c).getBoolean(KEY_HTTPS_ONLY,true);}
 static void setHttpsOnly(Context c,boolean v){prefs(c).edit().putBoolean(KEY_HTTPS_ONLY,v).apply();}

 static boolean hideConsent(Context c){return prefs(c).getBoolean(KEY_HIDE_CONSENT,false);}
 static void setHideConsent(Context c,boolean v){prefs(c).edit().putBoolean(KEY_HIDE_CONSENT,v).apply();}

 static String customCss(Context c){
  String v=prefs(c).getString(KEY_CUSTOM_CSS,"");
  return v==null?"":v;
 }
 static void setCustomCss(Context c,String v){
  prefs(c).edit().putString(KEY_CUSTOM_CSS,v==null?"":v).apply();
 }

 static List<String> validateSelectors(String raw){
  List<String> out=new ArrayList<>();
  if(raw==null||raw.isEmpty())return out;
  LinkedHashSet<String> seen=new LinkedHashSet<>();
  for(String part:raw.split("[,\\r\\n]+")){
   String s=part.trim();
   if(s.isEmpty())continue;
   checkSelector(s);
   if(seen.add(s)&&seen.size()>MAX_SELECTORS)
    throw new IllegalArgumentException("Use up to "+MAX_SELECTORS+" selectors");
  }
  out.addAll(seen);
  return out;
 }

 private static void checkSelector(String s){
  if(s.length()>MAX_SELECTOR_LEN)
   throw new IllegalArgumentException("Each selector must be "+MAX_SELECTOR_LEN+" characters or fewer");
  for(int i=0;i<s.length();i++){
   char ch=s.charAt(i);
   if(ch<0x20||ch==0x7f)
    throw new IllegalArgumentException("Selectors cannot contain control characters");
   if(ch=='{'||ch=='}'||ch==';'||ch=='@'||ch=='<'||ch=='>')
    throw new IllegalArgumentException("Disallowed character in selector: "+ch);
  }
  if(s.contains("\\0")||s.contains("/*")||s.contains("*/")||FORBIDDEN_FUNC.matcher(s).find())
   throw new IllegalArgumentException("Disallowed token in selector");
 }

 static String customCssScript(List<String> selectors){
  if(selectors==null||selectors.isEmpty())return CUSTOM_CSS_CLEAR_SCRIPT;
  StringBuilder css=new StringBuilder();
  int count=0;
  for(String raw:selectors){
   if(raw==null)continue;
   String s=raw.trim();
   if(s.isEmpty())continue;
   checkSelector(s);
   if(++count>MAX_SELECTORS)
    throw new IllegalArgumentException("Use up to "+MAX_SELECTORS+" selectors");
   if(css.length()>0)css.append(',');
   css.append(s);
  }
  if(count==0)return CUSTOM_CSS_CLEAR_SCRIPT;
  css.append("{display:none!important}");
  return "(()=>{try{if(!document.documentElement)return;"+
   "let s=document.getElementById('"+USER_STYLE_ID+"');"+
   "if(!s){s=document.createElement('style');s.id='"+USER_STYLE_ID+"';"+
   "(document.head||document.documentElement).appendChild(s)}"+
   "s.textContent="+jsString(css.toString())+";}catch(x){}})();";
 }

 private static String jsString(String s){
  StringBuilder b=new StringBuilder(s.length()+16);
  b.append('"');
  for(int i=0;i<s.length();i++){
   char ch=s.charAt(i);
   switch(ch){
    case '\\':b.append("\\\\");break;
    case '"':b.append("\\\"");break;
    case '\'':b.append("\\'");break;
    case '\n':b.append("\\n");break;
    case '\r':b.append("\\r");break;
    case '<':b.append("\\u003c");break;
    case '>':b.append("\\u003e");break;
    case '\u2028':b.append("\\u2028");break;
    case '\u2029':b.append("\\u2029");break;
    default:
     if(ch<0x20||ch==0x7f)b.append(String.format(Locale.ROOT,"\\u%04x",(int)ch));
     else b.append(ch);
   }
  }
  b.append('"');
  return b.toString();
 }

 /** Thread-safe per-tab log of up to 50 unique lowercased blocked hostnames. */
 static final class BlockedLog {
  private final LinkedHashMap<String,Integer> counts=
   new LinkedHashMap<String,Integer>(16,0.75f,true){
    @Override protected boolean removeEldestEntry(Map.Entry<String,Integer> eldest){
     return size()>MAX_BLOCKED_HOSTS;
    }
   };

  synchronized void record(String host){
   String h=cleanHost(host);
   if(h==null)return;
   Integer prev=counts.get(h);
   counts.put(h,prev==null?1:prev+1);
  }

  synchronized Map<String,Integer> snapshot(){
   List<Map.Entry<String,Integer>> entries=new ArrayList<>(counts.entrySet());
   Collections.sort(entries,(a,b)->{
    int cmp=Integer.compare(b.getValue(),a.getValue());
    return cmp!=0?cmp:a.getKey().compareTo(b.getKey());
   });
   LinkedHashMap<String,Integer> out=new LinkedHashMap<>(entries.size());
   for(Map.Entry<String,Integer> e:entries)out.put(e.getKey(),e.getValue());
   return Collections.unmodifiableMap(out);
  }

  synchronized void clear(){counts.clear();}

  private static String cleanHost(String raw){
   if(raw==null)return null;
   String s=raw.trim();
   int scheme=s.indexOf("://");
   if(scheme>=0)s=s.substring(scheme+3);
   int end=s.length();
   for(int i=0;i<s.length();i++){
    char ch=s.charAt(i);
    if(ch=='/'||ch=='?'||ch=='#'||ch<=' '){end=i;break;}
   }
   s=s.substring(0,end);
   int at=s.lastIndexOf('@');
   if(at>=0)s=s.substring(at+1);
   s=s.toLowerCase(Locale.ROOT);
   if(s.startsWith("[")){
    int close=s.indexOf(']');
    if(close<0)return null;
    s=s.substring(0,close+1);
    return IPV6_HOST.matcher(s).matches()?s:null;
   }
   int colon=s.indexOf(':');
   if(colon>=0)s=s.substring(0,colon);
   while(s.endsWith("."))s=s.substring(0,s.length()-1);
   if(s.isEmpty()||s.length()>253)return null;
   return IPV4_OR_HOST.matcher(s).matches()?s:null;
  }
 }
}
