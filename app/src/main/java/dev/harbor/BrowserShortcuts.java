package dev.harbor;

import android.app.AlertDialog;
import android.text.InputFilter;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;

/** Explicit home pins only. Page visits and private tab contents never populate this store. */
final class BrowserShortcuts {
 private static final String[] NAMES={"Wikipedia","Archive","DuckDuckGo"};
 private static final String[] LINKS={"https://www.wikipedia.org/","https://archive.org/","https://duckduckgo.com/"};
 private static final int[] ICONS={R.drawable.ic_book,R.drawable.ic_archive,R.drawable.ic_search};
 private static String key(int index){return "homeShortcut."+index;}
 private static String name(Main a,int i){return a.settings.getString(key(i)+".name",NAMES[i]);}
 private static String link(Main a,int i){return a.settings.getString(key(i)+".url",LINKS[i]);}

 static void populate(Main a,LinearLayout row){
  int[] colors={a.BLUE,a.MINT,a.BLUE};
  for(int i=0;i<LINKS.length;i++){
   if(i>0)a.gap(row,8);
   String url=link(a,i);
   a.shortcut(row,name(a,i),LINKS[i].equals(url)?ICONS[i]:R.drawable.ic_globe,url,colors[i],i);
  }
 }
 static void editMenu(Main a){
  String[] options=new String[LINKS.length];
  for(int i=0;i<options.length;i++)options[i]=name(a,i);
  new AlertDialog.Builder(a).setTitle("Edit a shortcut")
   .setItems(options,(d,i)->edit(a,i)).setNegativeButton("Cancel",null).show();
 }
 private static EditText field(Main a,String hint,String value,int limit,int kind){
  EditText e=new EditText(a);
  e.setHint(hint);e.setSingleLine(true);e.setInputType(kind);
  e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(limit)});
  e.setText(value);e.setSelectAllOnFocus(true);e.setMinimumHeight(a.dp(48));
  return e;
 }
 static void edit(Main a,int index){
  Main.Tab origin=a.current;
  LinearLayout body=a.layout(true);
  EditText label=field(a,"Shortcut name",name(a,index),32,InputType.TYPE_CLASS_TEXT);
  EditText url=field(a,"https://",link(a,index),2048,InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);
  body.addView(label,-1,-2);a.gap(body,8);body.addView(url,-1,-2);a.gap(body,12);
  body.addView(a.txt("Saved on this device and visible on all new tabs.",13,a.MUTE));
  String k=key(index);
  AlertDialog dialog=new AlertDialog.Builder(a).setTitle("Edit shortcut")
   .setView(a.scroll(body)).setNegativeButton("Cancel",null)
   .setNeutralButton("Reset",(d,i)->{
    a.settings.edit().remove(k+".name").remove(k+".url").apply();
    if(a.current==origin&&origin.home)a.home();
   }).setPositiveButton("Save",null).show();
  dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
   String target=url.getText().toString().trim();
   if(!target.contains("://"))target="https://"+target;
   if(!Transfer.safePage(target)){url.setError("Enter an HTTPS website address");return;}
   String title=label.getText().toString().trim();
   if(title.isEmpty())title=Main.host(target);
   a.settings.edit().putString(k+".name",title).putString(k+".url",target).apply();
   dialog.dismiss();
   if(a.current==origin&&origin.home)a.home();
  });
 }
}
