package dev.harbor;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.IDN;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

final class Doh {
 static final String PREFS="network";
 static final String KEY_MODE="dns_mode";
 static final String KEY_CUSTOM_URL="dns_custom_url";

 static final int MODE_SYSTEM=0;
 static final int MODE_CLOUDFLARE=1;
 static final int MODE_GOOGLE=2;
 static final int MODE_QUAD9=3;
 static final int MODE_CUSTOM=4;

 static final String CLOUDFLARE_URL="https://cloudflare-dns.com/dns-query";
 static final String GOOGLE_URL="https://dns.google/dns-query";
 static final String QUAD9_URL="https://dns.quad9.net/dns-query";

 static final int TYPE_A=1;
 static final int TYPE_AAAA=28;

 private static final int MAX_URL_LENGTH=2048;
 private static final int CONNECT_TIMEOUT_MS=3500;
 private static final int READ_TIMEOUT_MS=4500;
 private static final int MAX_RESPONSE_BYTES=65536;
 private static final int MAX_NAME_JUMPS=16;
 private static final int MAX_DNS_CACHE=256;
 private static final int MAX_TLS_CACHE=64;
 private static final long MIN_TTL_SEC=30L;
 private static final long MAX_TTL_SEC=300L;

 private static final Object CACHE_LOCK=new Object();
 private static final Object TLS_LOCK=new Object();

 private static volatile int activeMode=MODE_SYSTEM;
 private static volatile String activeCustomUrl="";
 private static volatile String activeEndpoint="";
 private static volatile long configGeneration=0L;

 private static final Map<String,CacheEntry> DNS_CACHE=new LinkedHashMap<String,CacheEntry>(64,0.75f,true){
  @Override protected boolean removeEldestEntry(Map.Entry<String,CacheEntry> eldest){
   return size()>MAX_DNS_CACHE;
  }
 };
 private static final Map<String,InFlight> IN_FLIGHT=new HashMap<>();

 private static final Map<String,TlsConfig> TLS_CACHE=new LinkedHashMap<String,TlsConfig>(32,0.75f,true){
  @Override protected boolean removeEldestEntry(Map.Entry<String,TlsConfig> eldest){
   return size()>MAX_TLS_CACHE;
  }
 };

 private static final class CacheEntry {
  final List<InetAddress> addresses;
  final long expiresAtMs;
  CacheEntry(List<InetAddress> addresses,long expiresAtMs){
   this.addresses=addresses;
   this.expiresAtMs=expiresAtMs;
  }
 }

 private static final class InFlight {
  boolean done;
  List<InetAddress> result;
  IOException error;
 }

 private static final class DnsResult {
  final List<InetAddress> addresses;
  final long ttlSec;
  DnsResult(List<InetAddress> addresses,long ttlSec){
   this.addresses=addresses;
   this.ttlSec=ttlSec;
  }
 }

 private static final class TlsConfig {
  final SSLSocketFactory socketFactory;
  final HostnameVerifier hostnameVerifier;
  TlsConfig(SSLSocketFactory socketFactory,HostnameVerifier hostnameVerifier){
   this.socketFactory=socketFactory;
   this.hostnameVerifier=hostnameVerifier;
  }
 }

 private Doh(){}

 static SharedPreferences prefs(Context c){
  Context app=c.getApplicationContext();
  return (app!=null?app:c).getSharedPreferences(PREFS,Context.MODE_PRIVATE);
 }

 static int mode(Context c){
  try{
   int m=prefs(c).getInt(KEY_MODE,MODE_SYSTEM);
   return m>=MODE_SYSTEM&&m<=MODE_CUSTOM?m:MODE_SYSTEM;
  }catch(ClassCastException ignored){
   return MODE_SYSTEM;
  }
 }

 static String customUrl(Context c){
  return validateUrl(prefs(c).getString(KEY_CUSTOM_URL,""));
 }

 static void load(Context c){
  int m=mode(c);
  String custom=customUrl(c);
  applyActive(m,custom);
 }

 static void save(Context c,int mode,String customUrl){
  int m=mode>=MODE_SYSTEM&&mode<=MODE_CUSTOM?mode:MODE_SYSTEM;
  String normalized=validateUrl(customUrl);
  if(m==MODE_CUSTOM&&normalized.isEmpty()){
   throw new IllegalArgumentException("Enter a valid HTTPS DoH URL");
  }
  prefs(c).edit()
   .putInt(KEY_MODE,m)
   .putString(KEY_CUSTOM_URL,normalized)
   .apply();
  applyActive(m,normalized);
 }

 private static void applyActive(int mode,String custom){
  String next=endpoint(mode,custom);
  synchronized(CACHE_LOCK){
   boolean changed=!next.equals(activeEndpoint);
   activeMode=mode;
   activeCustomUrl=custom;
   activeEndpoint=next;
   if(changed){
    configGeneration++;
    DNS_CACHE.clear();
   }
  }
 }

 static String endpoint(int mode,String customUrl){
  switch(mode){
   case MODE_CLOUDFLARE:return CLOUDFLARE_URL;
   case MODE_GOOGLE:return GOOGLE_URL;
   case MODE_QUAD9:return QUAD9_URL;
   case MODE_CUSTOM:return validateUrl(customUrl);
   default:return "";
  }
 }

 static String summary(Context c){
  int m=mode(c);
  switch(m){
   case MODE_CLOUDFLARE:return "Cloudflare";
   case MODE_GOOGLE:return "Google";
   case MODE_QUAD9:return "Quad9";
   case MODE_CUSTOM:{
    String u=customUrl(c);
    if(u.isEmpty())return "System default";
    try{
     String host=new URI(u).getHost();
     if(host==null||host.isEmpty())return "System default";
     return "Custom \u00b7 "+host.toLowerCase(Locale.ROOT);
    }catch(URISyntaxException e){
     return "System default";
    }
   }
   default:return "System default";
  }
 }

 static String validateUrl(String raw){
  if(raw==null)return "";
  for(int i=0;i<raw.length();i++){
   char ch=raw.charAt(i);
   if(ch<0x20||ch==0x7f)return "";
  }
  String s=raw.trim();
  if(s.isEmpty()||s.length()>MAX_URL_LENGTH)return "";
  for(int i=0;i<s.length();i++){
   char ch=s.charAt(i);
   if(ch<=0x20||ch>=0x7f||ch=='\\'||ch=='#'||Character.isWhitespace(ch))return "";
  }
  final URI uri;
  try{
   uri=new URI(s);
  }catch(URISyntaxException e){
   return "";
  }
  String scheme=uri.getScheme();
  if(scheme==null||!scheme.equalsIgnoreCase("https"))return "";
  if(uri.getRawUserInfo()!=null||uri.getUserInfo()!=null)return "";
  if(uri.getRawFragment()!=null)return "";
  String rawAuthority=uri.getRawAuthority();
  if(rawAuthority==null||rawAuthority.isEmpty()||rawAuthority.indexOf('@')>=0)return "";
  String host=uri.getHost();
  if(host==null||host.isEmpty())return "";
  int port=uri.getPort();
  if(port!=-1&&(port<1||port>65535))return "";
  // Reject dangling colon in authority (e.g. https://example.com:/dns-query)
  int closeBracket=rawAuthority.lastIndexOf(']');
  int portColon=rawAuthority.indexOf(':',closeBracket>=0?closeBracket+1:0);
  if(portColon>=0&&port==-1)return "";

  String hostLower=host.toLowerCase(Locale.ROOT);
  String rawPath=uri.getRawPath();
  if(rawPath==null||rawPath.isEmpty())rawPath="/";
  String rawQuery=uri.getRawQuery();

  StringBuilder out=new StringBuilder(s.length()+8);
  out.append("https://").append(hostLower);
  if(port>0&&port!=443)out.append(':').append(port);
  out.append(rawPath);
  if(rawQuery!=null)out.append('?').append(rawQuery);

  String normalized=out.toString();
  if(normalized.length()>MAX_URL_LENGTH)return "";
  try{
   new URL(normalized);
  }catch(IOException e){
   return "";
  }
  return normalized;
 }

 static HttpURLConnection open(URL url) throws IOException {
  if(url==null)throw new IOException("Null URL");
  String ep=activeEndpoint;
  if(ep.isEmpty())return (HttpURLConnection)url.openConnection();
  String protocol=url.getProtocol();
  if(protocol==null||!protocol.equalsIgnoreCase("https")){
   return (HttpURLConnection)url.openConnection();
  }
  String rawHost=url.getHost();
  if(rawHost==null||rawHost.isEmpty()){
   return (HttpURLConnection)url.openConnection();
  }
  if(isIpLiteral(rawHost)){
   String stripped=rawHost.startsWith("[")&&rawHost.endsWith("]")?rawHost.substring(1,rawHost.length()-1):rawHost;
   try{
    InetAddress lit=InetAddress.getByName(stripped);
    if(!isPublicAddress(lit))throw new IOException("Blocked non-public IP literal");
   }catch(UnknownHostException e){
    throw new IOException("Invalid IP literal",e);
   }
   return (HttpURLConnection)url.openConnection();
  }

  String originalHost=normalizeHost(rawHost);
  List<InetAddress> addrs=resolve(originalHost,ep);
  // Prefer IPv4 first on dual-stack results or try any reachable public address.
  InetAddress target=null;
  for(InetAddress candidate:addrs){
   if(candidate instanceof Inet4Address&&isPublicAddress(candidate)){target=candidate;break;}
  }
  if(target==null){
   for(InetAddress candidate:addrs){
    if(isPublicAddress(candidate)){target=candidate;break;}
   }
  }
  if(target==null){
   throw new IOException("Blocked non-public address for "+originalHost);
  }

  String ipHost;
  if(target instanceof Inet6Address){
   String addrStr=stripZone(target.getHostAddress());
   ipHost="["+addrStr+"]";
  }else{
   ipHost=target.getHostAddress();
  }

  int port=url.getPort();
  String file=url.getFile();
  if(file==null)file="";
  URL targetUrl=new URL("https",ipHost,port,file);

  HttpsURLConnection conn=(HttpsURLConnection)targetUrl.openConnection();
  String hostHeader=(port==-1||port==443)?originalHost:originalHost+":"+port;
  conn.setRequestProperty("Host",hostHeader);

  TlsConfig tls=tlsConfig(originalHost);
  conn.setSSLSocketFactory(tls.socketFactory);
  conn.setHostnameVerifier(tls.hostnameVerifier);
  return conn;
 }

 private static List<InetAddress> resolve(String host,String ep) throws IOException {
  String key=ep+"\0"+host;
  InFlight flight;
  boolean leader=false;
  long gen;

  synchronized(CACHE_LOCK){
   long now=SystemClock.elapsedRealtime();
   CacheEntry cached=DNS_CACHE.get(key);
   if(cached!=null){
    if(now<cached.expiresAtMs)return cached.addresses;
    DNS_CACHE.remove(key);
   }
   flight=IN_FLIGHT.get(key);
   if(flight==null){
    flight=new InFlight();
    IN_FLIGHT.put(key,flight);
    leader=true;
   }
   gen=configGeneration;
  }

  if(!leader){
   synchronized(flight){
    while(!flight.done){
     try{
      flight.wait();
     }catch(InterruptedException e){
      Thread.currentThread().interrupt();
      throw new InterruptedIOException("DoH lookup interrupted");
     }
    }
    if(flight.error!=null)throw flight.error;
    return flight.result;
   }
  }

  List<InetAddress> result=null;
  IOException error=null;
  try{
   DnsResult dns=queryAndFilter(ep,host);
   result=Collections.unmodifiableList(dns.addresses);
   long ttlSec=Math.max(MIN_TTL_SEC,Math.min(MAX_TTL_SEC,dns.ttlSec));
   long expiresAt=SystemClock.elapsedRealtime()+ttlSec*1000L;
   synchronized(CACHE_LOCK){
    if(gen==configGeneration){
     DNS_CACHE.put(key,new CacheEntry(result,expiresAt));
    }
   }
  }catch(IOException e){
   error=e;
  }catch(RuntimeException e){
   error=new IOException("DoH lookup failed for "+host,e);
  }finally{
   synchronized(CACHE_LOCK){
    if(IN_FLIGHT.get(key)==flight)IN_FLIGHT.remove(key);
   }
   synchronized(flight){
    flight.result=result;
    flight.error=error;
    flight.done=true;
    flight.notifyAll();
   }
  }
  if(error!=null)throw error;
  return result;
 }

 private static DnsResult queryAndFilter(String ep,String host) throws IOException {
  DnsResult aRes=queryOnce(ep,host,TYPE_A);
  if(!aRes.addresses.isEmpty()){
   return filterPublic(host,aRes);
  }
  DnsResult aaaaRes=queryOnce(ep,host,TYPE_AAAA);
  if(!aaaaRes.addresses.isEmpty()){
   return filterPublic(host,aaaaRes);
  }
  throw new UnknownHostException("No A/AAAA record for "+host);
 }

 private static DnsResult filterPublic(String host,DnsResult raw) throws IOException {
  List<InetAddress> allowed=new ArrayList<>(raw.addresses.size());
  for(InetAddress addr:raw.addresses){
   if(isPublicAddress(addr))allowed.add(addr);
  }
  if(allowed.isEmpty()){
   throw new IOException("Blocked non-public address for "+host);
  }
  return new DnsResult(allowed,raw.ttlSec);
 }

 private static DnsResult queryOnce(String ep,String host,int queryType) throws IOException {
  byte[] query=buildDnsQuery(host,queryType);
  HttpURLConnection conn=(HttpURLConnection)new URL(ep).openConnection();
  try{
   conn.setRequestMethod("POST");
   conn.setDoOutput(true);
   conn.setUseCaches(false);
   conn.setInstanceFollowRedirects(false);
   conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
   conn.setReadTimeout(READ_TIMEOUT_MS);
   conn.setFixedLengthStreamingMode(query.length);
   conn.setRequestProperty("Content-Type","application/dns-message");
   conn.setRequestProperty("Accept","application/dns-message");
   conn.setRequestProperty("Accept-Encoding","identity");

   try(OutputStream out=conn.getOutputStream()){
    out.write(query);
    out.flush();
   }

   int code=conn.getResponseCode();
   if(code!=HttpURLConnection.HTTP_OK){
    throw new IOException("DoH HTTP "+code);
   }
   String contentType=conn.getContentType();
   if(contentType!=null&&!contentType.trim().toLowerCase(Locale.ROOT).startsWith("application/dns-message")){
    throw new IOException("Unexpected DoH Content-Type: "+contentType);
   }
   long cl=conn.getContentLengthLong();
   if(cl>MAX_RESPONSE_BYTES){
    throw new IOException("DoH response exceeds 64 KiB limit");
   }
   byte[] wire;
   try(InputStream in=conn.getInputStream()){
    wire=readCapped(in,MAX_RESPONSE_BYTES);
   }
   return parseDnsResult(wire,queryType);
  }finally{
   conn.disconnect();
  }
 }

 private static byte[] readCapped(InputStream in,int maxBytes) throws IOException {
  ByteArrayOutputStream out=new ByteArrayOutputStream(512);
  byte[] buf=new byte[4096];
  int total=0;
  int n;
  while((n=in.read(buf))!=-1){
   total+=n;
   if(total>maxBytes){
    throw new IOException("DoH response exceeds 64 KiB limit");
   }
   out.write(buf,0,n);
  }
  return out.toByteArray();
 }

 static byte[] buildDnsQuery(String host,int queryType) throws IOException {
  String normalized=normalizeHost(host);
  if(normalized.isEmpty())throw new IOException("Empty hostname");
  String[] labels=normalized.split("\\.",-1);
  ByteArrayOutputStream out=new ByteArrayOutputStream(12+normalized.length()+6);
  // Header: ID=0 (RFC 8484 caching), RD=1, QDCOUNT=1
  out.write(0);out.write(0);
  out.write(0x01);out.write(0x00);
  out.write(0);out.write(1);
  out.write(0);out.write(0);
  out.write(0);out.write(0);
  out.write(0);out.write(0);

  int wireNameLen=1; // trailing root zero byte
  for(String label:labels){
   byte[] lb=label.getBytes(StandardCharsets.US_ASCII);
   if(lb.length==0||lb.length>63)throw new IOException("Invalid DNS label length");
   wireNameLen+=1+lb.length;
   if(wireNameLen>255)throw new IOException("DNS name too long");
   out.write(lb.length);
   out.write(lb);
  }
  out.write(0);
  out.write((queryType>>>8)&0xff);
  out.write(queryType&0xff);
  out.write(0);out.write(1); // QCLASS=IN
  return out.toByteArray();
 }

 static List<InetAddress> parseDnsResponse(byte[] wire,int queryType) throws IOException {
  return parseDnsResult(wire,queryType).addresses;
 }

 private static DnsResult parseDnsResult(byte[] wire,int queryType) throws IOException {
  if(wire==null||wire.length<12){
   throw new IOException("Truncated DNS response");
  }
  int flags=u16(wire,2);
  if((flags&0x8000)==0){
   throw new IOException("Invalid DNS response (QR=0)");
  }
  if((flags&0x0200)!=0){
   throw new IOException("Truncated DNS response (TC=1)");
  }
  int rcode=flags&0x000f;
  if(rcode==3){
   throw new UnknownHostException("NXDOMAIN");
  }
  if(rcode!=0){
   throw new IOException("DNS error RCODE="+rcode);
  }

  int qdCount=u16(wire,4);
  int anCount=u16(wire,6);
  int pos=12;

  for(int i=0;i<qdCount;i++){
   pos=skipDnsName(wire,pos);
   if(pos+4>wire.length)throw new IOException("Truncated DNS question");
   pos+=4;
  }

  List<InetAddress> addresses=new ArrayList<>();
  long minTtl=Long.MAX_VALUE;
  for(int i=0;i<anCount;i++){
   pos=skipDnsName(wire,pos);
   if(pos+10>wire.length)throw new IOException("Truncated DNS answer header");
   int type=u16(wire,pos);
   int clazz=u16(wire,pos+2);
   long ttlRaw=u32(wire,pos+4);
   // RFC 2181 §8: treat TTL with MSB set as 0
   long ttl=(ttlRaw&0x80000000L)!=0?0L:ttlRaw;
   int rdLength=u16(wire,pos+8);
   pos+=10;
   if(pos+rdLength>wire.length)throw new IOException("Truncated DNS answer data");

   if(clazz==1&&type==queryType){
    if(queryType==TYPE_A){
     if(rdLength!=4)throw new IOException("Invalid A record length");
    }else if(queryType==TYPE_AAAA){
     if(rdLength!=16)throw new IOException("Invalid AAAA record length");
    }
    byte[] addrBytes=Arrays.copyOfRange(wire,pos,pos+rdLength);
    addresses.add(InetAddress.getByAddress(addrBytes));
    if(ttl<minTtl)minTtl=ttl;
   }
   pos+=rdLength;
  }

  long finalTtl=minTtl==Long.MAX_VALUE?MIN_TTL_SEC:minTtl;
  return new DnsResult(addresses,finalTtl);
 }

 private static int skipDnsName(byte[] wire,int start) throws IOException {
  int pos=start;
  int endPos=-1;
  boolean jumped=false;
  int jumps=0;
  int totalLen=0;

  while(true){
   if(pos<0||pos>=wire.length)throw new IOException("Truncated DNS name");
   int len=wire[pos]&0xff;
   if(len==0){
    return jumped?endPos:pos+1;
   }
   int tag=len&0xc0;
   if(tag==0xc0){
    if(pos+1>=wire.length)throw new IOException("Truncated DNS pointer");
    int target=((len&0x3f)<<8)|(wire[pos+1]&0xff);
    // Strict backward-only check prevents cycles and forward jumps
    if(target<12||target>=pos)throw new IOException("Invalid DNS pointer offset");
    if(++jumps>MAX_NAME_JUMPS)throw new IOException("DNS pointer jump limit exceeded");
    if(!jumped){
     endPos=pos+2;
     jumped=true;
    }
    pos=target;
   }else if(tag!=0){
    throw new IOException("Invalid DNS label type");
   }else{
    totalLen+=len+1;
    if(totalLen>255)throw new IOException("DNS name too long");
    pos+=1+len;
    if(pos>=wire.length)throw new IOException("Truncated DNS label");
   }
  }
 }

 static boolean isPublicAddress(InetAddress addr){
  if(addr==null)return false;
  if(addr.isAnyLocalAddress()||addr.isLoopbackAddress()||
     addr.isLinkLocalAddress()||addr.isSiteLocalAddress()||
     addr.isMulticastAddress()){
   return false;
  }
  byte[] b=addr.getAddress();
  if(b.length==4){
   int b0=b[0]&0xff;
   int b1=b[1]&0xff;
   int b2=b[2]&0xff;
   // 0.0.0.0/8 ("this network")
   if(b0==0)return false;
   // 10.0.0.0/8 (RFC 1918)
   if(b0==10)return false;
   // 100.64.0.0/10 (CGNAT RFC 6598)
   if(b0==100&&(b1&0xc0)==64)return false;
   // 127.0.0.0/8 (loopback)
   if(b0==127)return false;
   // 169.254.0.0/16 (link-local)
   if(b0==169&&b1==254)return false;
   // 172.16.0.0/12 (RFC 1918)
   if(b0==172&&(b1&0xf0)==16)return false;
   // 192.0.0.0/24 (IETF Protocol Assignments)
   if(b0==192&&b1==0&&b2==0)return false;
   // 192.0.2.0/24 (TEST-NET-1)
   if(b0==192&&b1==0&&b2==2)return false;
   // 192.168.0.0/16 (RFC 1918)
   if(b0==192&&b1==168)return false;
   // 198.18.0.0/15 (Benchmarking RFC 2544)
   if(b0==198&&(b1&0xfe)==18)return false;
   // 198.51.100.0/24 (TEST-NET-2)
   if(b0==198&&b1==51&&b2==100)return false;
   // 203.0.113.0/24 (TEST-NET-3)
   if(b0==203&&b1==0&&b2==113)return false;
   // 224.0.0.0/4 (multicast) and 240.0.0.0/4 (reserved, includes 255.255.255.255)
   if(b0>=224)return false;
   return true;
  }
  if(b.length==16){
   int b0=b[0]&0xff;
   int b1=b[1]&0xff;
   int b2=b[2]&0xff;
   int b3=b[3]&0xff;
   int b4=b[4]&0xff;
   int b5=b[5]&0xff;
   // IPv6 ULA fc00::/7
   if((b0&0xfe)==0xfc)return false;
   // IPv6 link-local fe80::/10, site-local fec0::/10, multicast ff00::/8
   if(b0==0xfe&&(b1&0xc0)==0x80)return false;
   if(b0==0xfe&&(b1&0xc0)==0xc0)return false;
   if(b0==0xff)return false;
   // Check ::ffff:0:0/96 (IPv4-mapped) and ::/96 (IPv4-compatible)
   boolean first10Zero=true;
   for(int i=0;i<10;i++){
    if(b[i]!=0){first10Zero=false;break;}
   }
   if(first10Zero){
    int b10=b[10]&0xff;
    int b11=b[11]&0xff;
    if(b10==0xff&&b11==0xff){
     try{
      byte[] v4={b[12],b[13],b[14],b[15]};
      return isPublicAddress(InetAddress.getByAddress(v4));
     }catch(UnknownHostException e){
      return false;
     }
    }
    if(b10==0&&b11==0)return false;
   }
   // 2001:db8::/32 (Documentation)
   if(b0==0x20&&b1==0x01&&b2==0x0d&&b3==0xb8)return false;
   // 2001::/32 (Teredo)
   if(b0==0x20&&b1==0x01&&b2==0x00&&b3==0x00)return false;
   // 2002::/16 (6to4)
   if(b0==0x20&&b1==0x02)return false;
   // 64:ff9b::/96 and 64:ff9b:1::/48 (NAT64)
   if(b0==0x00&&b1==0x64&&b2==0xff&&b3==0x9b){
    if(b4==0x00&&b5==0x01)return false;
    boolean midZero=true;
    for(int i=4;i<12;i++){
     if(b[i]!=0){midZero=false;break;}
    }
    if(midZero)return false;
   }
   return true;
  }
  return false;
 }

 private static TlsConfig tlsConfig(String originalHost){
  synchronized(TLS_LOCK){
   TlsConfig existing=TLS_CACHE.get(originalHost);
   if(existing!=null)return existing;
   SSLSocketFactory base=(SSLSocketFactory)SSLSocketFactory.getDefault();
   SSLSocketFactory factory=new SniSocketFactory(base,originalHost);
   HostnameVerifier verifier=(ignored,session)->
    HttpsURLConnection.getDefaultHostnameVerifier().verify(originalHost,session);
   TlsConfig created=new TlsConfig(factory,verifier);
   TLS_CACHE.put(originalHost,created);
   return created;
  }
 }

 private static final class SniSocketFactory extends SSLSocketFactory {
  private final SSLSocketFactory delegate;
  private final String sniHost;

  SniSocketFactory(SSLSocketFactory delegate,String sniHost){
   this.delegate=delegate;
   this.sniHost=sniHost;
  }

  private Socket configure(Socket s){
   if(s instanceof SSLSocket){
    SSLSocket ssl=(SSLSocket)s;
    SSLParameters params=ssl.getSSLParameters();
    if(params==null)params=new SSLParameters();
    try{params.setServerNames(Collections.singletonList(new SNIHostName(sniHost)));}
    catch(IllegalArgumentException ignored){}
    params.setEndpointIdentificationAlgorithm("HTTPS");
    ssl.setSSLParameters(params);
   }
   return s;
  }

  @Override public String[] getDefaultCipherSuites(){return delegate.getDefaultCipherSuites();}
  @Override public String[] getSupportedCipherSuites(){return delegate.getSupportedCipherSuites();}

  @Override public Socket createSocket() throws IOException {
   return configure(delegate.createSocket());
  }
  @Override public Socket createSocket(Socket s,String host,int port,boolean autoClose) throws IOException {
   return configure(delegate.createSocket(s,sniHost,port,autoClose));
  }
  @Override public Socket createSocket(String host,int port) throws IOException {
   return configure(delegate.createSocket(host,port));
  }
  @Override public Socket createSocket(String host,int port,InetAddress localHost,int localPort) throws IOException {
   return configure(delegate.createSocket(host,port,localHost,localPort));
  }
  @Override public Socket createSocket(InetAddress host,int port) throws IOException {
   return configure(delegate.createSocket(host,port));
  }
  @Override public Socket createSocket(InetAddress address,int port,InetAddress localAddress,int localPort) throws IOException {
   return configure(delegate.createSocket(address,port,localAddress,localPort));
  }
 }

 private static String normalizeHost(String host) throws IOException {
  String h=host.trim().toLowerCase(Locale.ROOT);
  if(h.endsWith("."))h=h.substring(0,h.length()-1);
  if(h.isEmpty())throw new IOException("Empty hostname");
  for(int i=0;i<h.length();i++){
   char ch=h.charAt(i);
   if(ch<=0x20||ch==0x7f)throw new IOException("Invalid hostname");
   if(ch>0x7f){
    try{
     return IDN.toASCII(h,IDN.ALLOW_UNASSIGNED).toLowerCase(Locale.ROOT);
    }catch(IllegalArgumentException e){
     throw new IOException("Invalid IDN hostname",e);
    }
   }
  }
  return h;
 }

 private static String stripZone(String hostAddr){
  int pct=hostAddr.indexOf('%');
  return pct>=0?hostAddr.substring(0,pct):hostAddr;
 }

 static boolean isIpLiteral(String host){
  if(host==null||host.isEmpty())return false;
  String h=host.trim();
  if(h.startsWith("[")&&h.endsWith("]")&&h.length()>2){
   return isIpv6Literal(h.substring(1,h.length()-1));
  }
  if(h.indexOf(':')>=0){
   return isIpv6Literal(h);
  }
  return parseIpv4Bytes(h)!=null||isLegacyNumericIpv4(h);
 }

 private static boolean isLegacyNumericIpv4(String s){
  String[] parts=s.split("\\.",-1);
  if(parts.length<1||parts.length>4)return false;
  long[] vals=new long[parts.length];
  for(int i=0;i<parts.length;i++){
   long v=parseIpv4Part(parts[i]);
   if(v<0)return false;
   vals[i]=v;
  }
  for(int i=0;i<parts.length-1;i++){
   if(vals[i]>0xffL)return false;
  }
  long lastMax=(1L<<(8*(5-parts.length)))-1L;
  return vals[parts.length-1]<=lastMax;
 }

 private static long parseIpv4Part(String p){
  if(p.isEmpty()||p.length()>16)return -1L;
  int base=10;
  int start=0;
  if(p.length()>2&&p.charAt(0)=='0'&&(p.charAt(1)=='x'||p.charAt(1)=='X')){
   base=16;
   start=2;
  }else if(p.length()>1&&p.charAt(0)=='0'){
   base=8;
   start=1;
  }
  if(start>=p.length())return -1L;
  long v=0L;
  for(int i=start;i<p.length();i++){
   char c=p.charAt(i);
   int d=Character.digit(c,base);
   if(d<0)return -1L;
   v=v*base+d;
   if(v>0xffffffffL)return -1L;
  }
  return v;
 }

 private static byte[] parseIpv4Bytes(String s){
  int len=s.length();
  if(len<7||len>15)return null;
  byte[] out=new byte[4];
  int part=0;
  int val=0;
  int digits=0;
  for(int i=0;i<=len;i++){
   char c=i<len?s.charAt(i):'.';
   if(c=='.'){
    if(digits==0||part>=4||val>255)return null;
    out[part++]=(byte)val;
    val=0;
    digits=0;
   }else if(c>='0'&&c<='9'){
    digits++;
    if(digits>3)return null;
    val=val*10+(c-'0');
   }else{
    return null;
   }
  }
  return part==4?out:null;
 }

 private static boolean isIpv6Literal(String raw){
  String s=raw;
  int pct=s.indexOf('%');
  if(pct>=0){
   if(pct==0||pct==s.length()-1)return false;
   s=s.substring(0,pct);
  }
  if(s.isEmpty()||s.length()>45)return false;
  int dbl=s.indexOf("::");
  if(dbl>=0&&s.indexOf("::",dbl+2)>=0)return false;

  String left=dbl>=0?s.substring(0,dbl):s;
  String right=dbl>=0?s.substring(dbl+2):"";

  int leftGroups=countIpv6Groups(left,dbl<0);
  if(leftGroups<0)return false;
  int rightGroups=right.isEmpty()?0:countIpv6Groups(right,true);
  if(rightGroups<0)return false;

  int total=leftGroups+rightGroups;
  return dbl>=0?total<8:total==8;
 }

 private static int countIpv6Groups(String s,boolean allowTrailingV4){
  if(s.isEmpty())return 0;
  if(s.startsWith(":")||s.endsWith(":"))return -1;
  String[] parts=s.split(":",-1);
  int count=0;
  for(int i=0;i<parts.length;i++){
   String p=parts[i];
   if(p.isEmpty())return -1;
   if(allowTrailingV4&&i==parts.length-1&&p.indexOf('.')>=0){
    if(parseIpv4Bytes(p)==null)return -1;
    count+=2;
   }else{
    if(p.length()>4)return -1;
    for(int j=0;j<p.length();j++){
     if(!isHexDigit(p.charAt(j)))return -1;
    }
    count++;
   }
  }
  return count;
 }

 private static boolean isHexDigit(char c){
  return (c>='0'&&c<='9')||(c>='a'&&c<='f')||(c>='A'&&c<='F');
 }

 private static int u16(byte[] b,int off){
  return ((b[off]&0xff)<<8)|(b[off+1]&0xff);
 }

 private static long u32(byte[] b,int off){
  return ((b[off]&0xffL)<<24)|((b[off+1]&0xffL)<<16)|((b[off+2]&0xffL)<<8)|(b[off+3]&0xffL);
 }
}
