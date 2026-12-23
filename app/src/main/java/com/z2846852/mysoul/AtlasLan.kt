package com.z2846852.mysoul

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.InputStream
import java.net.*
import java.security.*
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.concurrent.*
import javax.net.ssl.*

/** One in-memory capability per session. Only the current Wi-Fi interface is bound. */
internal class AtlasLan(private val app:Context,private val journal:AtlasJournal,private val html:String,private val onRaw:()->Unit) {
    private val random=SecureRandom()
    private val pin=(1..12).map{"23456789ABCDEFGHJKLMNPQRSTUVWXYZ"[random.nextInt(32)]}.joinToString("")
    @Volatile private var server:SSLServerSocket?=null
    private val pool=ThreadPoolExecutor(0,6,10,TimeUnit.SECONDS,SynchronousQueue())
    private val clients=ConcurrentHashMap.newKeySet<SSLSocket>()
    @Volatile var graph=""
    @Volatile var address=""
    private set
    private fun wifi():Inet4Address{
        val cm=app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network=cm.activeNetwork?:error("请连接家庭 Wi-Fi")
        check(cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)==true){"请切换到家庭 Wi-Fi"}
        return cm.getLinkProperties(network)?.linkAddresses?.map{it.address}?.filterIsInstance<Inet4Address>()
            ?.firstOrNull{it.isSiteLocalAddress}?:error("未找到家庭 Wi-Fi IPv4 地址")
    }
    fun start(){
        val ip=wifi()
        val alias="mythink-atlas-tls-v1"
        val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        if(!ks.containsAlias(alias)){
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC,"AndroidKeyStore").apply{
                initialize(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                    .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1")).setDigests(KeyProperties.DIGEST_SHA256).build())
                generateKeyPair()
            }
        }
        val cert=ks.getCertificate(alias) as X509Certificate
        val km=object:X509ExtendedKeyManager(){
            override fun getClientAliases(type:String?,issuers:Array<out Principal>?)=null
            override fun chooseClientAlias(types:Array<out String>?,issuers:Array<out Principal>?,socket:Socket?)=null
            override fun getServerAliases(type:String?,issuers:Array<out Principal>?)=if(type=="EC")arrayOf(alias) else null
            override fun chooseServerAlias(type:String?,issuers:Array<out Principal>?,socket:Socket?)=if(type=="EC")alias else null
            override fun chooseEngineServerAlias(type:String?,issuers:Array<out Principal>?,engine:SSLEngine?)=if(type=="EC")alias else null
            override fun getCertificateChain(name:String?)=if(name==alias)arrayOf(cert) else null
            override fun getPrivateKey(name:String?)=if(name==alias)ks.getKey(alias,null) as PrivateKey else null
        }
        val tls=SSLContext.getInstance("TLS").apply{init(arrayOf<KeyManager>(km),null,random)}
        val ss=tls.serverSocketFactory.createServerSocket(0,8,ip) as SSLServerSocket
        ss.enabledProtocols=ss.supportedProtocols.filter{it=="TLSv1.2"||it=="TLSv1.3"}.toTypedArray()
        val host=ip.hostAddress+":"+ss.localPort
        val fp=MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString(":"){"%02X".format(it)}
        address="https://"+host+"\n配对码  "+pin+"\n\n仅在可信家庭网络使用。首次连接为自签证书，核对电脑证书 SHA-256 后再输入配对码。\n"+fp+"\n\n共享 My Diary 缓存或本机图谱及已确认的原文，可提交新原文。关闭图谱即停止，已传给电脑的数据无法撤回。"
        server=ss
        Thread({
            try{
                while(!ss.isClosed){
                    val c=ss.accept() as SSLSocket
                    clients.add(c)
                    try{pool.execute{
                        try{c.use{if(!ss.isClosed&&wifi()==ip&&it.inetAddress.isSiteLocalAddress)serve(it,host)}}
                        catch(_:Exception){}finally{clients.remove(c)}
                    }}catch(_:RejectedExecutionException){clients.remove(c);c.close()}
                }
            }catch(_:Exception){}finally{stop()}
        },"atlas-wifi").start()
    }
    fun stop(){
        runCatching{server?.close()}
        pool.shutdownNow()
        clients.forEach{runCatching{it.close()}}
        graph=""
        address=""
    }
    private fun serve(c:SSLSocket,host:String){
        c.soTimeout=7000
        val input=c.inputStream.buffered()
        val first=line(input)
        val headers=mutableMapOf<String,String>()
        var size=0
        while(true){
            val s=line(input)
            if(s.isEmpty())break
            size+=s.length
            require(size<16384&&s.contains(':'))
            val key=s.substringBefore(':').lowercase()
            require(key !in headers)
            headers[key]=s.substringAfter(':').trim()
        }
        fun reply(code:String,s:String,mime:String="text/plain"){
            val bytes=s.toByteArray()
            val out=c.outputStream
            val head="HTTP/1.1 "+code+"\r\nConnection: close\r\nContent-Type: "+mime+"; charset=utf-8\r\nContent-Length: "+bytes.size+
                "\r\nCache-Control: no-store\r\nX-Frame-Options: DENY\r\nX-Content-Type-Options: nosniff\r\nReferrer-Policy: no-referrer\r\n\r\n"
            out.write(head.toByteArray());out.write(bytes);out.flush()
        }
        if(headers["host"]!=host||headers.containsKey("transfer-encoding"))return reply("403 Forbidden","拒绝访问")
        if(first=="GET / HTTP/1.1")return reply("200 OK",html,"text/html")
        if(headers["origin"]!="https://"+host||!MessageDigest.isEqual(pin.toByteArray(),headers["x-atlas"].orEmpty().toByteArray()))
            return reply("403 Forbidden","配对码错误或已失效")
        when(first){
            "POST /graph HTTP/1.1"->reply("200 OK",graph,"application/json")
            "POST /raw HTTP/1.1"->{
                val n=headers["content-length"]?.toIntOrNull()?:0
                if(n !in 1..64000)return reply("400 Bad Request","最多 16000 字符")
                val bytes=ByteArray(n)
                java.io.DataInputStream(input).readFully(bytes)
                val raw=String(bytes,Charsets.UTF_8).trim()
                if(raw.length !in 1..16000)return reply("400 Bad Request","请输入 1 至 16000 字符")
                if(server?.isClosed!=false)return
                journal.add(raw)
                onRaw()
                reply("200 OK","已存手机，已请求同步 My Diary。上传状态见手机。")
            }
            else->reply("404 Not Found","未找到")
        }
    }
    private fun line(input:InputStream):String{
        val buf=StringBuilder()
        while(buf.length<4096){
            val b=input.read()
            require(b>=0)
            if(b==10)return buf.toString().trimEnd('\r')
            buf.append(b.toChar())
        }
        error("header too long")
    }
}
