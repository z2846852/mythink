package com.z2846852.mysoul
import java.io.File
fun main(){
 val queries = listOf("下雨天","睡不着觉","汽车故障","海边度假","错过航班","参加婚礼","加班","餐厅吃饭","跑步锻炼","搬家")
 val target = listOf("刚出门就撑伞，鞋都湿了","躺到凌晨两点，闭上眼还是清醒","发动机冒烟，只好叫拖车","阳光沙滩，蓝色浪花打在脚背","赶到机场时登机口已经关闭","新郎给新娘戴上戒指，亲友们鼓掌","办公室只剩我，深夜还在改代码","服务员端来两盘热菜，我们打开菜单继续点单","穿着运动鞋沿操场慢跑五公里","打包行李请货车把家具运去新住处")
 val miss = listOf("雨停了才出门","明天打算买辆汽车","睡了九个小时醒来","飞机准点落地","取消海滩旅行","在家看电视","下班回家","健身房关门了","家里停电","商店关门")
 val docs=target+miss+List(80){ "第"+it+"次去"+listOf("菜场买东西","图书馆看书","公园赏花","河边钓鱼","商场买衣服","医院挂号","车站接客","博物馆参观")[it%8] }
 MeaningEncoder(File("model.onnx").readBytes(), File("vocab.txt").readLines()).use { enc ->
  val index=MeaningIndex()
  queries.forEachIndexed{i,q-> val r=index.rank(docs,q,{it},enc::embed){};println(q+" expectedRank="+(r.indexOf(target[i])+1)+" top="+r.take(2))}
 }
}
