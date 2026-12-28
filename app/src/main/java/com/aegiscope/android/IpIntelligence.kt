package com.aegiscope.android

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.work.*
import java.io.*
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

data class IpIntelRecord(val countryCode:String?=null,val countryName:String?=null,val region:String?=null,val city:String?=null,val asn:Long?=null,val asnOrganization:String?=null)
data class IpIntelStatus(val dataset:String,val lastSuccess:Long?,val rowCount:Int,val status:String,val error:String?)

/** Indexed on-device IP ranges. Dataset replacement is transactional. */
class IpIntelDatabase(context:Context):SQLiteOpenHelper(context.applicationContext,"aegiscope_ipintel.db",null,1){
 override fun onCreate(db:SQLiteDatabase){
  db.execSQL("CREATE TABLE ranges(dataset TEXT NOT NULL,start_ip INTEGER NOT NULL,end_ip INTEGER NOT NULL,country TEXT,region TEXT,city TEXT,asn INTEGER,org TEXT)")
  db.execSQL("CREATE INDEX range_lookup ON ranges(dataset,start_ip)")
  db.execSQL("CREATE TABLE state(dataset TEXT PRIMARY KEY,checksum TEXT,last_success INTEGER,row_count INTEGER NOT NULL,status TEXT NOT NULL,error TEXT)")
 }
 override fun onUpgrade(db:SQLiteDatabase,oldVersion:Int,newVersion:Int)=Unit
 @Synchronized fun checksum(id:String)=readableDatabase.query("state",arrayOf("checksum"),"dataset=?",arrayOf(id),null,null,null).use{if(it.moveToFirst())it.getString(0)else null}
 @Synchronized fun rowCount(id:String)=readableDatabase.query("state",arrayOf("row_count"),"dataset=?",arrayOf(id),null,null,null).use{if(it.moveToFirst())it.getInt(0)else 0}
 @Synchronized fun markCurrent(id:String,sum:String){val v=ContentValues().apply{put("dataset",id);put("checksum",sum);put("last_success",System.currentTimeMillis()/1000);put("row_count",rowCount(id));put("status","CURRENT");putNull("error")};writableDatabase.insertWithOnConflict("state",null,v,SQLiteDatabase.CONFLICT_REPLACE)}
 @Synchronized fun fail(id:String,error:String){
  val old=readableDatabase.query("state",arrayOf("checksum","last_success","row_count"),"dataset=?",arrayOf(id),null,null,null).use{c->if(c.moveToFirst())Triple(c.getString(0),if(c.isNull(1))null else c.getLong(1),c.getInt(2))else Triple(null,null,0)}
  val v=ContentValues().apply{put("dataset",id);put("checksum",old.first);if(old.second==null)putNull("last_success")else put("last_success",old.second!!);put("row_count",old.third);put("status","FAILED");put("error",error.take(300))}
  writableDatabase.insertWithOnConflict("state",null,v,SQLiteDatabase.CONFLICT_REPLACE)
 }
 @Synchronized fun statuses():List<IpIntelStatus>{val out=mutableListOf<IpIntelStatus>();readableDatabase.query("state",arrayOf("dataset","last_success","row_count","status","error"),null,null,null,null,"dataset").use{c->while(c.moveToNext())out+=IpIntelStatus(c.getString(0),if(c.isNull(1))null else c.getLong(1),c.getInt(2),c.getString(3),c.getString(4))};return out}
 @Synchronized fun replace(id:String,sum:String,input:InputStream,gzip:Boolean):Int{
  val source=if(gzip)GZIPInputStream(input)else input;val reader=BufferedReader(InputStreamReader(source,Charsets.UTF_8),128*1024);val db=writableDatabase;var count=0;var previous=-1L
  db.beginTransaction()
  try{
   db.delete("ranges","dataset=?",arrayOf(id))
   val st=db.compileStatement("INSERT INTO ranges(dataset,start_ip,end_ip,country,region,city,asn,org) VALUES(?,?,?,?,?,?,?,?)")
   reader.forEachLine{line->if(line.isBlank())return@forEachLine
    val f=parseCsv(line);require(f.size>=3){"Malformed "+id+" CSV row."}
    val start=f[0].trim().toLong();val end=f[1].trim().toLong();require(start>=0&&end>=start&&end<=4294967295L&&start>=previous){"Invalid or unsorted "+id+" range."};previous=start
    val country=if(id=="country"||id=="city")f[2].trim().uppercase(Locale.ROOT)else null
    if(country!=null)require(country.matches(Regex("[A-Z]{2}"))){"Invalid country code."}
    val region=if(id=="city")listOfNotNull(f.getOrNull(3),f.getOrNull(4)).map{it.trim()}.filter{it.isNotBlank()}.distinct().joinToString(", ").takeIf{it.isNotBlank()}else null
    val city=if(id=="city")f.getOrNull(5)?.trim()?.takeIf{it.isNotBlank()}else null
    val asn=if(id=="asn")f[2].trim().toLong()else null
    val org=if(id=="asn")f.getOrNull(3)?.trim()?.takeIf{it.isNotBlank()}else null
    st.clearBindings();st.bindString(1,id);st.bindLong(2,start);st.bindLong(3,end)
    if(country==null)st.bindNull(4)else st.bindString(4,country);if(region==null)st.bindNull(5)else st.bindString(5,region);if(city==null)st.bindNull(6)else st.bindString(6,city);if(asn==null)st.bindNull(7)else st.bindLong(7,asn);if(org==null)st.bindNull(8)else st.bindString(8,org)
    st.executeInsert();count++;require(count<=2500000){id+" range count exceeds safety limit."}
   }
   require(count>=if(id=="country")10000 else 50000){id+" dataset is incomplete ("+count+" rows)."}
   val v=ContentValues().apply{put("dataset",id);put("checksum",sum);put("last_success",System.currentTimeMillis()/1000);put("row_count",count);put("status","CURRENT");putNull("error")}
   db.insertWithOnConflict("state",null,v,SQLiteDatabase.CONFLICT_REPLACE);db.setTransactionSuccessful()
  }finally{db.endTransaction();runCatching{reader.close()}}
  return count
 }
 @Synchronized fun lookup(id:String,ip:Long):IpIntelRecord?=readableDatabase.query("ranges",arrayOf("country","region","city","asn","org"),"dataset=? AND start_ip<=? AND end_ip>=?",arrayOf(id,ip.toString(),ip.toString()),null,null,"start_ip DESC","1").use{c->if(!c.moveToFirst())null else IpIntelRecord(c.getString(0),null,c.getString(1),c.getString(2),if(c.isNull(3))null else c.getLong(3),c.getString(4))}
 private fun parseCsv(line:String):List<String>{val out=mutableListOf<String>();val field=StringBuilder();var quoted=false;var i=0;while(i<line.length){val ch=line[i];if(quoted){if(ch=='"'&&i+1<line.length&&line[i+1]=='"'){field.append('"');i++}else if(ch=='"')quoted=false else field.append(ch)}else when(ch){'"'->if(field.isEmpty())quoted=true else field.append(ch);','->{out+=field.toString();field.setLength(0)};else->field.append(ch)};i++};require(!quoted){"Malformed quoted CSV."};out+=field.toString();return out}
}
class IpIntelLookup(context:Context):AutoCloseable{
 private val db=IpIntelDatabase(context);private val bundled=OfflineCountryLookup.fromAssets(context)
 @Synchronized fun lookup(address:String):IpIntelRecord?{val ip=OfflineCountryLookup.parseIpv4(address)?:return null;if(!OfflineCountryLookup.isPublicIpv4(ip))return null
  val country=db.lookup("country",ip)?:bundled.lookup(address)?.let{IpIntelRecord(it.code,it.name)};val city=db.lookup("city",ip);val asn=db.lookup("asn",ip);if(country==null&&city==null&&asn==null)return null
  val code=country?.countryCode?:city?.countryCode;return IpIntelRecord(code,code?.let{Locale("",it).getDisplayCountry(Locale.ENGLISH).ifBlank{it}},city?.region,city?.city,asn?.asn,asn?.asnOrganization)
 }
 override fun close(){db.close()}
}
object IpIntelSync{
 private data class Source(val id:String,val file:String,val gzip:Boolean,val max:Long)
 private val sources=listOf(Source("country","server-country-ipv4-num.csv",false,30L*1024*1024),Source("city","dbip-city-ipv4-num.csv.gz",true,100L*1024*1024),Source("asn","origin-asn-ipv4-num.csv",false,60L*1024*1024))
 private const val BASE="https://github.com/sapics/ip-location-db/releases/download/"
 fun run(context:Context):Pair<Int,Int>{var updated=0;var failed=0;IpIntelDatabase(context).use{db->sources.forEach{s->try{
  val sum=checksum(s.file);if(db.checksum(s.id)==sum&&db.rowCount(s.id)>0)db.markCurrent(s.id,sum)else{val f=download(s,context.cacheDir);try{f.inputStream().use{db.replace(s.id,sum,it,s.gzip)}}finally{f.delete()};updated++}
 }catch(e:Exception){failed++;db.fail(s.id,e.message?:e.javaClass.simpleName)}}};return updated to failed}
 private fun checksum(name:String):String{val u=URL(BASE+"checksum/"+name+".sha256");val value=String(request(u,131072),Charsets.UTF_8).trim().substringBefore(' ');require(value.matches(Regex("[0-9a-fA-F]{64}"))){"Invalid checksum for "+name};return value.lowercase(Locale.ROOT)}
 private fun download(s:Source,dir:File):File{val f=File(dir,"ipintel-"+s.id+".tmp");f.delete();val c=(URL(BASE+"latest/"+s.file).openConnection() as HttpURLConnection).apply{connectTimeout=30000;readTimeout=90000;instanceFollowRedirects=true;setRequestProperty("User-Agent","Aegiscope-Android/2.1")}
  try{require(c.responseCode in 200..299){"HTTP "+c.responseCode+" downloading "+s.id};c.inputStream.use{input->f.outputStream().buffered().use{out->val b=ByteArray(65536);var total=0L;while(true){val n=input.read(b);if(n<0)break;total+=n;require(total<=s.max){s.id+" database exceeds size limit"};out.write(b,0,n)}}}}finally{c.disconnect()}
  require(sha(f)==checksum(s.file)){s.id+" SHA-256 verification failed"};require(f.length()>0){"Empty "+s.id+" database"};return f
 }
 private fun sha(f:File):String{val d=MessageDigest.getInstance("SHA-256");f.inputStream().buffered().use{val b=ByteArray(65536);while(true){val n=it.read(b);if(n<0)break;d.update(b,0,n)}};return d.digest().joinToString(""){"%02x".format(it)}}
 private fun request(u:URL,limit:Int):ByteArray{val c=(u.openConnection() as HttpURLConnection).apply{connectTimeout=15000;readTimeout=30000;instanceFollowRedirects=true};try{require(c.responseCode in 200..299){"HTTP "+c.responseCode+" from "+u.host};return c.inputStream.use{input->val out=ByteArrayOutputStream();val b=ByteArray(4096);var total=0;while(true){val n=input.read(b);if(n<0)break;total+=n;require(total<=limit){"Checksum response too large"};out.write(b,0,n)};out.toByteArray()}}finally{c.disconnect()}}
}
class IpIntelRefreshWorker(context:Context,params:WorkerParameters):Worker(context,params){override fun doWork():Result=try{val r=IpIntelSync.run(applicationContext);if(r.second==0)Result.success()else Result.retry()}catch(_:Exception){Result.retry()}}
object IpIntelScheduler{
 fun schedule(context:Context){val req=PeriodicWorkRequestBuilder<IpIntelRefreshWorker>(24,TimeUnit.HOURS).setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build()).build();WorkManager.getInstance(context).enqueueUniquePeriodicWork("aegiscope-ipintel-daily",ExistingPeriodicWorkPolicy.UPDATE,req)}
 fun refreshInitial(context:Context){val req=OneTimeWorkRequestBuilder<IpIntelRefreshWorker>().setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build()).build();WorkManager.getInstance(context).enqueueUniqueWork("aegiscope-ipintel-initial",ExistingWorkPolicy.KEEP,req)}
 fun refreshNow(context:Context){val req=OneTimeWorkRequestBuilder<IpIntelRefreshWorker>().setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build();WorkManager.getInstance(context).enqueueUniqueWork("aegiscope-ipintel-manual",ExistingWorkPolicy.REPLACE,req)}
}
