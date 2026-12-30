package dev.harbor;
import java.io.*;
import java.util.*;
import java.util.regex.Pattern;
final class Feed {
 static volatile Set<String> active=Collections.emptySet();
 static volatile Set<String> pro=Collections.emptySet();
 static final Pattern DOMAIN=Pattern.compile("[a-z0-9-]{1,63}(\\.[a-z0-9-]{1,63})+");
 static Set<String> parse(InputStream in)throws IOException{
  BufferedReader reader=new BufferedReader(new InputStreamReader(in,"UTF-8"));
  HashSet<String> set=new HashSet<>();
  int expected=-1;
  String line;
  while((line=reader.readLine())!=null){
   if(line.startsWith("# Number of entries: "))expected=Integer.parseInt(line.substring(21).trim());
   if(line.startsWith("#")||line.isEmpty())continue;
   if(line.length()>253||!DOMAIN.matcher(line).matches()||set.size()>=250000)throw new IOException("Bad filter");
   set.add(line);
  }
  if(set.size()!=expected||expected<5000)throw new IOException("Incomplete list");
  return set;
 }
 static boolean matches(String host){
  return matches(host,false);
 }
 static boolean matches(String host,boolean strict){
  Set<String> rules=active,extra=pro;
  while(host.contains(".")){
   if(rules.contains(host)||(strict&&extra.contains(host)))return true;
   host=host.substring(host.indexOf('.')+1);
  }
  return false;
 }
}
