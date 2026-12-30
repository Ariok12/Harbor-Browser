package dev.harbor;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Build;
import android.os.CancellationSignal;

/** Optional biometric and device-credential lock preferences and prompt helpers. */
final class AppLock {
 static final String PREFS="app_lock";
 static final String KEY_LOCK_APP="lock_app";
 static final String KEY_LOCK_SENSITIVE="lock_sensitive";

 @androidx.annotation.RequiresApi(30)
 private static int authenticators30(){
  return BiometricManager.Authenticators.BIOMETRIC_WEAK|BiometricManager.Authenticators.DEVICE_CREDENTIAL;
 }

 private AppLock(){}

 private static SharedPreferences prefs(Context c){
  return c.getSharedPreferences(PREFS,Context.MODE_PRIVATE);
 }

 static boolean lockOnResume(Context c){
  return c!=null&&prefs(c).getBoolean(KEY_LOCK_APP,false);
 }
 static void setLockOnResume(Context c,boolean on){
  if(c!=null)prefs(c).edit().putBoolean(KEY_LOCK_APP,on).apply();
 }

 static boolean lockSensitive(Context c){
  return c!=null&&prefs(c).getBoolean(KEY_LOCK_SENSITIVE,false);
 }
 static void setLockSensitive(Context c,boolean on){
  if(c!=null)prefs(c).edit().putBoolean(KEY_LOCK_SENSITIVE,on).apply();
 }

 private static boolean isDeviceSecure(Context c){
  try{
   KeyguardManager km=c.getSystemService(KeyguardManager.class);
   return km!=null&&km.isDeviceSecure();
  }catch(RuntimeException ignored){
   return false;
  }
 }

 static boolean canAuthenticate(Context c){
  if(c==null)return false;
  if(isDeviceSecure(c))return true;
  if(Build.VERSION.SDK_INT>=30){
   try{
    BiometricManager bm=c.getSystemService(BiometricManager.class);
    return bm!=null&&bm.canAuthenticate(authenticators30())==BiometricManager.BIOMETRIC_SUCCESS;
   }catch(RuntimeException ignored){
    return false;
   }
  }
  return false;
 }

 static void prompt(Activity activity,String title,String subtitle,int credentialReqCode,Runnable onSuccess,Runnable onCancel){
  if(activity==null||!canAuthenticate(activity)){
   run(onSuccess);
   return;
  }
  String safeTitle=title!=null&&!title.isEmpty()?title:"Unlock Harbor";
  BiometricPrompt.AuthenticationCallback cb=new BiometricPrompt.AuthenticationCallback(){
   @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result){
    run(onSuccess);
   }
   @Override public void onAuthenticationError(int errorCode,CharSequence errString){
    if(shouldFallback(errorCode)&&isDeviceSecure(activity)){
     confirmCredentialFallback(activity,safeTitle,subtitle,credentialReqCode,onSuccess);
     return;
    }
    run(onCancel);
   }
  };
  if(Build.VERSION.SDK_INT>=30){
   promptApi30(activity,safeTitle,subtitle,credentialReqCode,cb,onSuccess);
  }else{
   promptApi29(activity,safeTitle,subtitle,credentialReqCode,cb,onSuccess);
  }
 }

 @androidx.annotation.RequiresApi(30)
 private static void promptApi30(Activity activity,String title,String subtitle,int credentialReqCode,
  BiometricPrompt.AuthenticationCallback cb,Runnable onSuccess){
  try{
   BiometricPrompt.Builder b=new BiometricPrompt.Builder(activity)
    .setTitle(title)
    .setAllowedAuthenticators(authenticators30());
   if(subtitle!=null&&!subtitle.isEmpty())b.setSubtitle(subtitle);
   b.build().authenticate(new CancellationSignal(),activity.getMainExecutor(),cb);
  }catch(RuntimeException ignored){
   confirmCredentialFallback(activity,title,subtitle,credentialReqCode,onSuccess);
  }
 }

 @SuppressWarnings("deprecation")
 private static void promptApi29(Activity activity,String title,String subtitle,int credentialReqCode,
  BiometricPrompt.AuthenticationCallback cb,Runnable onSuccess){
  boolean biometricReady=false;
  try{
   BiometricManager bm=activity.getSystemService(BiometricManager.class);
   biometricReady=bm!=null&&bm.canAuthenticate()==BiometricManager.BIOMETRIC_SUCCESS;
  }catch(RuntimeException ignored){}
  if(!biometricReady){
   confirmCredentialFallback(activity,title,subtitle,credentialReqCode,onSuccess);
   return;
  }
  try{
   BiometricPrompt.Builder b=new BiometricPrompt.Builder(activity)
    .setTitle(title)
    .setDeviceCredentialAllowed(true);
   if(subtitle!=null&&!subtitle.isEmpty())b.setSubtitle(subtitle);
   b.build().authenticate(new CancellationSignal(),activity.getMainExecutor(),cb);
  }catch(RuntimeException ignored){
   confirmCredentialFallback(activity,title,subtitle,credentialReqCode,onSuccess);
  }
 }

 private static boolean shouldFallback(int errorCode){
  if(errorCode==BiometricPrompt.BIOMETRIC_ERROR_NO_BIOMETRICS
   ||errorCode==BiometricPrompt.BIOMETRIC_ERROR_HW_UNAVAILABLE
   ||errorCode==BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED)return true;
  if(Build.VERSION.SDK_INT>=30){
   return errorCode==BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED
    ||errorCode==BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE;
  }
  return false;
 }

 @SuppressWarnings("deprecation")
 private static void confirmCredentialFallback(Activity activity,String title,String subtitle,int credentialReqCode,Runnable onSuccess){
  try{
   KeyguardManager km=activity.getSystemService(KeyguardManager.class);
   Intent i=km!=null?km.createConfirmDeviceCredentialIntent(title,subtitle):null;
   if(i!=null){
    activity.startActivityForResult(i,credentialReqCode);
    return;
   }
  }catch(RuntimeException ignored){}
  run(onSuccess);
 }

 private static void run(Runnable r){
  if(r!=null)r.run();
 }
}
