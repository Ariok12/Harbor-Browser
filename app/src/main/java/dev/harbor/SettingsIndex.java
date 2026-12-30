package dev.harbor;

import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import android.text.*;
import java.util.*;

/** Search the actual setting labels and descriptions, including translated values. */
final class SettingsIndex {
 private final Main a;
 private final LinearLayout page,body,rail;
 private final EditText input;
 private final TextView empty;
 private final ScrollView results;
 private final ImageView clear;
 private final ArrayList<TextView> chips=new ArrayList<>();
 private final ArrayList<LinearLayout> groups=new ArrayList<>();
 private int active;

 SettingsIndex(Main app){
  a=app;
  page=a.layout(true);
  LinearLayout header=a.layout(true);
  a.pad(header,18,12);page.addView(header,-1,-2);
  TextView title=a.bold("Settings",29,a.WHITE);
  title.setAccessibilityHeading(true);header.addView(title);
  a.gap(header,12);
  LinearLayout search=a.layout(false);a.box(search,a.CARD,16);header.addView(search,-1,-2);
  a.gap(search,14);search.addView(a.icon(R.drawable.ic_search,a.MUTE),a.dp(20),a.dp(20));
  a.gap(search,10);
  input=new EditText(a);input.setSingleLine();input.setHint("Search settings");
  input.setTextColor(a.WHITE);input.setHintTextColor(a.MUTE);input.setTextSize(16);
  input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);input.setBackground(null);
  input.setMinimumHeight(a.dp(48));a.flex(search,input);
  clear=a.tool(search,R.drawable.ic_close,"Clear search",()->input.setText(""));
  clear.setVisibility(View.INVISIBLE);
  HorizontalScrollView horizontal=new HorizontalScrollView(a);horizontal.setHorizontalScrollBarEnabled(false);
  rail=a.layout(false);a.pad(rail,18,0);horizontal.addView(rail,-2,-2);
  page.addView(horizontal,-1,-2);
  chip("All");
  body=a.layout(true);
  results=a.scroll(body);a.pad(body,18,4);a.fill(page,results);
  empty=a.txt("No matching settings. Try a different search.",15,a.MUTE);
  a.pad(empty,0,24);empty.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
  empty.setVisibility(View.GONE);body.addView(empty,-1,-2);
  input.setOnEditorActionListener((v,action,event)->{
   if(action!=EditorInfo.IME_ACTION_SEARCH)return false;
   input.clearFocus();a.blur();return true;
  });
  input.addTextChangedListener(new TextWatcher(){
   public void beforeTextChanged(CharSequence s,int start,int count,int after){}
   public void onTextChanged(CharSequence s,int start,int before,int count){}
   public void afterTextChanged(Editable s){
    clear.setVisibility(s.length()==0?View.INVISIBLE:View.VISIBLE);
    if(s.length()>0){active=0;horizontal.scrollTo(0,0);}
    filter();
   }
  });
 }
 private void chip(String label){
  int index=chips.size();
  if(index>0)a.gap(rail,7);
  TextView chip=a.button(label,false,()->{
   input.setText("");input.clearFocus();a.blur();
   active=index;filter();
  });
  chip.setTextSize(14);a.pad(chip,14,6);
  chips.add(chip);rail.addView(chip,-2,-2);
 }
 LinearLayout group(String label,String aliases){
  chip(label);
  LinearLayout group=a.layout(true);group.setTag(aliases);
  body.addView(group,-1,-2);groups.add(group);
  a.section(group,label);
  return group;
 }
 private static void text(View v,StringBuilder out){
  if(v instanceof TextView)out.append(' ').append(((TextView)v).getText());
  if(v instanceof ViewGroup){
   ViewGroup group=(ViewGroup)v;
   for(int i=0;i<group.getChildCount();i++)text(group.getChildAt(i),out);
  }
 }
 private static String normalize(String s){
  return s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]","");
 }
 private void filter(){
  String[] terms=input.getText().toString().trim().split("\\s+");
  int found=0;
  for(int i=0;i<chips.size();i++){
   TextView chip=chips.get(i);chip.setSelected(i==active);
   chip.setTextColor(i==active?a.INK:a.MUTE);a.box(chip,i==active?a.MINT:a.CARD,22);
   if(i==0)continue;
   LinearLayout group=groups.get(i-1);
   boolean show=active==0||active==i;
   if(show&&input.length()>0){
    StringBuilder content=new StringBuilder(group.getTag().toString());
    text(group,content);
    String haystack=normalize(content.toString());
    for(String word:terms)if(!haystack.contains(normalize(word))){show=false;break;}
   }
   group.setVisibility(show?View.VISIBLE:View.GONE);
   if(show)found++;
  }
  empty.setVisibility(found==0?View.VISIBLE:View.GONE);
  results.scrollTo(0,0);
 }
 void appearance(){
  LinearLayout card=a.card(group("Appearance","colors colours style OLED night display theme"));
  card.addView(a.bold("App theme",16,a.WHITE));a.gap(card,10);
  LinearLayout modes=a.layout(false);card.addView(modes,-1,-2);
  a.gap(card,16);card.addView(a.bold("Accent color",16,a.WHITE));a.gap(card,10);
  LinearLayout colors=a.layout(false);card.addView(colors,-1,-2);
  for(int i=0;i<HarborUI.MODES.length;i++){
   final int choice=i;
   if(i>0)a.gap(modes,6);
   TextView t=a.button(HarborUI.MODES[i],false,()->{
    a.applyPalette(choice,a.accent);drawAppearance(modes,colors);
   });
   a.pad(t,3,7);t.setTextSize(14);a.flex(modes,t);
  }
  for(int i=0;i<HarborUI.ACCENTS.length;i++){
   final int choice=i;
   LinearLayout tile=a.layout(true);tile.setGravity(Gravity.CENTER);a.pad(tile,0,6);
   TextView dot=a.bold("",18,a.INK);dot.setGravity(Gravity.CENTER);
   tile.addView(dot,a.dp(30),a.dp(30));a.gap(tile,4);
   tile.addView(a.txt(HarborUI.ACCENTS[i],13,a.WHITE));
   tile.setContentDescription(HarborUI.ACCENTS[i]+" accent");
   a.tap(tile,()->{a.applyPalette(a.mode,choice);drawAppearance(modes,colors);});
   a.flex(colors,tile);
  }
  drawAppearance(modes,colors);
 }
 private void drawAppearance(LinearLayout modes,LinearLayout colors){
  for(int i=0;i<HarborUI.MODES.length;i++){
   TextView t=(TextView)modes.getChildAt(i*2);boolean selected=i==a.mode;
   t.setSelected(selected);t.setTextColor(selected?a.INK:a.WHITE);
   a.box(t,selected?a.MINT:a.LINE,14);
  }
  for(int i=0;i<HarborUI.ACCENTS.length;i++){
   LinearLayout tile=(LinearLayout)colors.getChildAt(i);
   tile.setSelected(i==a.accent);a.box(tile,i==a.accent?a.TEAL:0,14);
   TextView dot=(TextView)tile.getChildAt(0);dot.setText(i==a.accent?"✓":"");
   dot.setTextColor(a.INK);a.box(dot,(a.mode==2?HarborUI.DAY:HarborUI.NIGHT)[i],15);
  }
 }
 View finish(){
  a.gap(body,22);String version="";
  try{version=a.getPackageManager().getPackageInfo(a.getPackageName(),0).versionName;}
  catch(android.content.pm.PackageManager.NameNotFoundException ignored){}
  TextView footer=a.txt("Harbor "+version+" · yt-dlp "+YouTubeCatalog.VERSION,13,a.MUTE);
  footer.setGravity(Gravity.CENTER);body.addView(footer,-1,-2);a.gap(body,24);
  filter();return page;
 }
}
