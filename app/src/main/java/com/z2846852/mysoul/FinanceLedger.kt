package com.z2846852.mysoul

import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

/** Append-only, human-readable ledger stored inside 杂记.txt. Amounts are integer fen. */
internal object FinanceLedger {
    const val TITLE="财务流水"
    const val SUMMARY_PATH="财务余额.md"
    val presets=listOf("招行","平安","中行","微信","支付宝","平安灵活宝","余额宝")
    private const val PREFIX="@ledger-v1|"
    enum class Kind(val label:String){ ADD("入账 ＋"), SUB("出账 －"), TRANSFER("转账"), BALANCE("记余额") }
    data class Entry(val id:String,val date:LocalDate,val kind:Kind,val fen:Long,val account:String,val to:String="",val note:String="")
    data class Account(val name:String,val balance:Long?,val anchored:LocalDate?)
    private fun validField(s:String,max:Int)=s.length<=max&&s.none{it=='|'||it=='\n'||it=='\r'||it.isISOControl()}
    fun amount(raw:String):Long {
        val s=raw.trim().lowercase()
        val wan=s.endsWith("万")||s.endsWith("w")
        val digits=if(wan)s.dropLast(1).trim() else s
        require(Regex("""[0-9]{1,11}(?:\.[0-9]{1,6})?""").matches(digits)){"金额格式：例如 120.50 或 2万"}
        val fen=BigDecimal(digits).movePointRight(if(wan)6 else 2).longValueExact()
        require(fen in 0..9_999_999_999_999L){"金额超出范围"}
        return fen
    }
    fun money(fen:Long)=BigDecimal.valueOf(fen,2).stripTrailingZeros().toPlainString()+" 元"
    fun encode(e:Entry):String{
        require(UUID.fromString(e.id).toString()==e.id){"流水编号无效"}
        require(e.date.year in 1900..9999){"日期无效"}
        require(e.fen in (if(e.kind==Kind.BALANCE)0L else 1L)..9_999_999_999_999L){"金额需大于零（余额可为零）"}
        require(e.account.isNotBlank()&&e.account==e.account.trim()&&validField(e.account,32)){"请填账户名，最多 32 字"}
        require(if(e.kind==Kind.TRANSFER)e.to.isNotBlank()&&e.to!=e.account&&e.to==e.to.trim()&&validField(e.to,32) else e.to.isEmpty()){"转入与转出账户不能相同"}
        require(validField(e.note,160)){"备注不超过 160 字，不能有换行或 |"}
        return PREFIX+listOf(e.id,e.date.toString(),e.kind.name,e.fen.toString(),e.account,e.to,e.note).joinToString("|")
    }
    private fun section(text:String):DiaryFormat.Section?{
        val all=DiaryFormat.parse(text).sections.filter{it.chapter&&it.title==TITLE}
        check(all.size<=1){"发现重复的财务流水章节，未更改"}
        return all.singleOrNull()
    }
    fun read(text:String):List<Entry>{
        val chapter=section(text)?:return emptyList()
        val rows=text.substring(chapter.bodyStart,chapter.end).lineSequence()
            .map{it.trim()}.filter{it.startsWith(PREFIX)}.map{line->
                val p=line.removePrefix(PREFIX).split('|')
                check(p.size==7){"存在无法读取的财务流水，请检查杂记原文"}
                val e=Entry(p[0],LocalDate.parse(p[1]),Kind.valueOf(p[2]),p[3].toLong(),p[4],p[5],p[6])
                encode(e)
                e
            }.toList()
        val unique=rows.distinct()
        check(unique.distinctBy{it.id}.size==unique.size){"同一流水编号内容不同，请先处理冲突"}
        return unique
    }
    fun append(text:String,e:Entry):String{
        val line=encode(e)
        val rows=read(text)
        val existing=rows.firstOrNull{it.id==e.id}
        if(existing!=null){require(existing==e){"流水编号已存在"};return text}
        val chapter=section(text)?:error("请先下拉杂记，获取财务流水章")
        val nl=if(text.contains("\r\n"))"\r\n" else "\n"
        val at=chapter.end
        val before=text.substring(0,at)
        val after=text.substring(at)
        val separator=if(before.endsWith("\n"))"" else nl
        return before+separator+line+nl+nl+after
    }
    fun accountCards(rows:List<Entry>):List<Account>{
        val recorded=accounts(rows).associateBy{it.name}
        return (presets+recorded.keys).distinct().map{recorded[it]?:Account(it,null,null)}
    }

    private fun md(s:String)=s.map{if(it in "\\|\u0060*_[]<>&#~!") "\\$it" else it.toString()}.joinToString("")

    /** Derived from the exact diary revision that is committed beside it. Never merge/edit this view as data. */
    fun summary(text:String):String?{
        if(section(text)==null)return null
        val rows=read(text)
        return buildString{
            append("# 财务余额\n\n")
            append("由《杂记》的财务流水生成。金额单位：人民币元。未核对不等于零；账户间转账不计作收支。\n\n")
            append("| 账户 | 当前余额 | 最近核对日 |\n| --- | ---: | --- |\n")
            for(a in accountCards(rows)){
                append("| ").append(md(a.name)).append(" | ")
                append(a.balance?.let(::money)?:"未核对").append(" | ").append(a.anchored?:"—").append(" |\n")
            }
            append("\n## 最近流水\n\n")
            if(rows.isEmpty())append("暂无记录。\n")
            for(e in rows.asReversed().sortedByDescending{it.date}.take(20)){
                append("- ").append(e.date).append(" · ").append(e.kind.label).append(" · ").append(md(e.account))
                if(e.kind==Kind.TRANSFER)append(" → ").append(md(e.to))
                append(" · ").append(money(e.fen))
                if(e.note.isNotBlank())append(" · ").append(md(e.note))
                append('\n')
            }
        }
    }

    fun accounts(rows:List<Entry>):List<Account>{
        val accounts=linkedMapOf<String,Account>()
        fun delta(account:String,fen:Long){
            val old=accounts[account]?:Account(account,null,null)
            accounts[account]=old.copy(balance=old.balance?.let{Math.addExact(it,fen)})
        }
        for(row in rows.sortedBy{it.date}){
            when(row.kind){
                Kind.ADD->delta(row.account,row.fen)
                Kind.SUB->delta(row.account,-row.fen)
                Kind.TRANSFER->{delta(row.account,-row.fen);delta(row.to,row.fen)}
                Kind.BALANCE->accounts[row.account]=Account(row.account,row.fen,row.date)
            }
        }
        return accounts.values.sortedBy{it.name}
    }
}
