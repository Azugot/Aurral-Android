package dev.aurral.android

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer

// iTunes metadata atoms. Keep mdat at its original offset even on fast-start files.
internal object M4aTags {
    private fun int(n:Int) = ByteBuffer.allocate(4).putInt(n).array()
    private fun atom(type:String,bytes:ByteArray) = int(8+bytes.size)+type.toByteArray(Charsets.ISO_8859_1)+bytes
    private fun item(type:String,kind:Int,data:ByteArray) = atom(type,atom("data",int(kind)+int(0)+data))
    fun write(file:File, fields:Map<String,String>, picture:ByteArray?) {
        val tags=java.io.ByteArrayOutputStream()
        fields.filterValues { it.isNotBlank() }.forEach { (key,value) ->
            if(key=="trkn" || key=="disk") {
                val number=value.substringBefore('/').toIntOrNull() ?: return@forEach
                val total=value.substringAfter('/',"0").toIntOrNull() ?: 0
                tags.write(item(key,0,int(number)+int(total shl 16)))
            } else tags.write(item(key,1,value.toByteArray()))
        }
        if(picture!=null) tags.write(item("covr",if(picture.firstOrNull()==0x89.toByte()) 14 else 13,picture))
        val handler=atom("hdlr",ByteArray(8)+"mdirappl".toByteArray()+ByteArray(9))
        val udta=atom("udta",atom("meta",int(0)+handler+atom("ilst",tags.toByteArray())))
        RandomAccessFile(file,"rw").use { io ->
            var pos=0L
            while(pos+8<=io.length()) {
                io.seek(pos)
                val size=io.readInt().toLong() and 0xffffffffL
                val type=io.readInt()
                val length=if(size==1L) io.readLong() else size
                check(length>=8 && length<=io.length()-pos)
                if(type==0x6d6f6f76) {
                    check(size in 8..33554432)
                    val body=ByteArray(size.toInt()-8)
                    io.readFully(body)
                    val newMovie=atom("moov",body+udta)
                    if(pos+size==io.length()) io.seek(pos)
                    else {
                        io.seek(pos+4)
                        io.writeBytes("free")
                        io.seek(io.length())
                    }
                    io.write(newMovie)
                    return
                }
                pos+=length
            }
            error("Missing movie header")
        }
    }
}
