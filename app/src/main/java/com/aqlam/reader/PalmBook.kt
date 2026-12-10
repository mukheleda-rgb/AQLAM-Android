package com.aqlam.reader
import java.io.File
import java.io.RandomAccessFile
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
internal object PalmBook{
 internal fun decompress(data:ByteArray,limit:Int):ByteArray{
  val out=ByteArray(limit.coerceIn(0,1_000_000));var i=0;var n=0
  while(i<data.size&&n<out.size){val c=data[i++].toInt() and 255
   when{c==0||c in 9..127->out[n++]=c.toByte()
    c in 1..8->{require(i+c<=data.size);repeat(c){if(n<out.size)out[n++]=data[i];i++}}
    c in 128..191->{require(i<data.size);val pair=(c shl 8) or (data[i++].toInt() and 255);val distance=(pair shr 3) and 0x7ff;val count=(pair and 7)+3;require(distance in 1..n);repeat(count){if(n<out.size){out[n]=out[n-distance];n++}}}
    else->{out[n++]=32;if(n<out.size)out[n++]=(c xor 0x80).toByte()}
   }
  };return out.copyOf(n)
 }
 internal fun stripTrailing(data:ByteArray,flags:Int):ByteArray{
  var end=data.size;var bits=flags ushr 1
  while(bits!=0){if(bits and 1!=0){var length=0;var shift=0;var pos=end-1;var complete=false;while(pos>=0&&shift<28){val v=data[pos--].toInt() and 255;length=length or ((v and 127) shl shift);shift+=7;if(v and 128!=0){complete=true;break}};require(complete&&length>0&&length<=end);end-=length};bits=bits ushr 1}
  if(flags and 1!=0){require(end>0);val count=(data[end-1].toInt() and 3)+1;require(count<=end);end-=count};return data.copyOf(end)
 }
 fun read(file:File,limit:Int):String=try{RandomAccessFile(file,"r").use{f->
  require(f.length()>100);f.seek(76);val count=f.readUnsignedShort();require(count in 2..30000);val offsets=LongArray(count+1)
  repeat(count){i->offsets[i]=f.readInt().toLong() and 0xffffffffL;f.readInt()};offsets[count]=f.length()
  require(offsets[0]>=78L+count*8L&&(0 until count).all{offsets[it]<offsets[it+1]})
  f.seek(offsets[0]);val header=ByteArray(minOf(4096L,offsets[1]-offsets[0]).toInt());f.readFully(header);require(header.size>=40&&String(header,16,4,Charsets.US_ASCII)=="MOBI")
  val b=ByteBuffer.wrap(header).order(ByteOrder.BIG_ENDIAN);val compression=b.getShort(0).toInt() and 65535;val textSize=b.getInt(4);val records=b.getShort(8).toInt() and 65535;val encryption=b.getShort(12).toInt() and 65535;val encoding=b.getInt(28);val version=b.getInt(36)
  require(encryption==0&&compression in 1..2&&version in 1..8&&textSize>=0&&records in 1 until count)
  val headerLength=b.getInt(20);val flags=if(headerLength>=228&&header.size>=244)b.getShort(242).toInt() and 65535 else 0
  val max=minOf(textSize,limit*4,4_000_000);val out=ByteArrayOutputStream()
  for(i in 1..records){if(out.size()>=max)break;val size=offsets[i+1]-offsets[i];require(size in 1..1_000_000);f.seek(offsets[i]);val data=ByteArray(size.toInt());f.readFully(data);val clean=stripTrailing(data,flags);val raw=if(compression==2)decompress(clean,minOf(65536,max-out.size()))else clean;out.write(raw,0,minOf(raw.size,max-out.size()))}
  val charset=if(encoding==65001)Charsets.UTF_8 else java.nio.charset.Charset.forName("windows-1252")
  android.text.Html.fromHtml(out.toByteArray().toString(charset),0).toString().take(limit)
 }}catch(e:Exception){""}
}
