package com.aqlam.reader
import android.content.Context
import androidx.room.*
@Entity(tableName="books")
internal data class IndexedBook(@PrimaryKey val path:String,val title:String,val size:Long,val modified:Long,val sample:String?=null)
@Dao internal interface BookIndexDao{
 @Query("SELECT path,title,size,modified,NULL AS sample FROM books") suspend fun all():List<IndexedBook>
 @Query("SELECT sample FROM books WHERE path=:path AND modified=:modified AND size=:size") suspend fun cached(path:String,modified:Long,size:Long):String?
 @Query("UPDATE books SET sample=:sample WHERE path=:path AND modified=:modified AND size=:size") suspend fun save(path:String,modified:Long,size:Long,sample:String)
 @Insert(onConflict=OnConflictStrategy.REPLACE) suspend fun put(books:List<IndexedBook>)
 @Query("DELETE FROM books WHERE path=:path") suspend fun remove(path:String)
}
@Database(entities=[IndexedBook::class],version=1,exportSchema=false)
internal abstract class LibraryIndex:RoomDatabase(){
 abstract fun dao():BookIndexDao
 suspend fun refresh(found:List<IndexedBook>){
  withTransaction{
   val old=dao().all().associateBy{it.path};val paths=found.map{it.path}.toHashSet()
   val changes=found.filter{val o=old[it.path];o==null||o.modified!=it.modified||o.size!=it.size||o.title!=it.title}
   if(changes.isNotEmpty())dao().put(changes)
   old.keys.filterNot{it in paths}.forEach{dao().remove(it)}
  }
 }
 suspend fun cached(path:String,modified:Long,size:Long)=dao().cached(path,modified,size)
 suspend fun saveContent(path:String,modified:Long,size:Long,sample:String)=dao().save(path,modified,size,sample.take(60000))
 companion object{fun open(context:Context)=Room.databaseBuilder(context.applicationContext,LibraryIndex::class.java,"aqlam-index.db").build()}
}
