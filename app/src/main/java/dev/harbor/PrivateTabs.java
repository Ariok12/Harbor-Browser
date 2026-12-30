package dev.harbor;

import android.webkit.WebView;
import androidx.webkit.ProfileStore;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;
import java.util.UUID;

/** Access only on the UI thread. Never fall back to the default cookie store. */
final class PrivateTabs {
 private static final String PREFIX="harbor-private-";
 private static String session;
 private static int open;
 static boolean supported(){return WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE);}
 static void cleanUnused(){
  if(!supported())return;
  try{
   ProfileStore store=ProfileStore.getInstance();
   for(String id:store.getAllProfileNames())if(id.startsWith(PREFIX)&&!id.equals(session)){
    try{store.deleteProfile(id);}catch(RuntimeException ignored){}
   }
  }catch(RuntimeException ignored){}
 }
 @android.annotation.SuppressLint("RequiresFeature")
 static void attach(WebView web){
  if(!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE))throw new UnsupportedOperationException();
  String id=session==null?PREFIX+UUID.randomUUID():session;
  WebViewCompat.setProfile(web,id);
  session=id;open++;
 }
 static void release(){
  if(open>0&&--open==0){session=null;cleanUnused();}
 }
}