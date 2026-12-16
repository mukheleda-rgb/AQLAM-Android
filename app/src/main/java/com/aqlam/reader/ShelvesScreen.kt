package com.aqlam.reader

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlin.math.abs
import org.json.JSONArray

@Composable
internal fun MainActivity.ShelvesScreen(
    model: ShelvesViewModel,
    arabic: Boolean,
    visibleBooks: List<BookEntry>,
    indexedBooks: List<BookEntry>,
    automaticShelves: List<Shelf>,
    autoShelves: Boolean,
    autoMode: Int,
    favoriteShelf: String,
    shelfRevision: Int,
    coverSize: Float,
    opacity: Float,
    onNewShelf: () -> Unit,
    onAutoShelves: (Boolean) -> Unit,
    onAutoMode: (Int) -> Unit,
    onChooseBooks: (Shelf) -> Unit,
    onFavoriteShelf: (String) -> Unit,
    onRenameShelf: (Shelf) -> Unit,
    onRemoveShelf: (Shelf) -> Unit,
    onOpenBook: (BookEntry) -> Unit,
    onBookOptions: (BookEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    val prefs = repositories.settings
    val labels = aqlamResources(arabic)
    val shelves by model.shelves.collectAsState()
    val visiblePaths = remember(visibleBooks) { visibleBooks.mapTo(HashSet()) { it.path } }
    val indexedPaths = remember(indexedBooks) { indexedBooks.mapTo(HashSet()) { it.path } }
    val allShown = shelves.filter { shelf ->
        shelf.paths.isEmpty() || shelf.paths.any { it in visiblePaths } || shelf.paths.none { it in indexedPaths }
    } + automaticShelves
    var shelfOrder by remember(shelfRevision) {
     mutableStateOf(repositories.books.shelfOrder())
    }
    val shown=allShown.sortedBy{sh->shelfOrder.indexOf(sh.id).let{if(it<0)Int.MAX_VALUE else it}}
    val shelfState=rememberLazyListState()
    LazyColumn(modifier.clipToBounds(),state=shelfState,verticalArrangement=Arrangement.spacedBy(16.dp)) {
     item(key="shelf-header"){
      Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
       OutlinedButton(onClick={onNewShelf()},modifier=Modifier.weight(1f),contentPadding=PaddingValues(horizontal=8.dp)){Text(labels.getString(R.string.local_ui_new_shelf),maxLines=1)}
       FilterChip(selected=autoShelves,onClick={onAutoShelves(!autoShelves)},label={Text(labels.getString(R.string.local_ui_auto_shelves),maxLines=1)})
      }
     }
     if(autoShelves)item(key="shelf-mode"){Row(Modifier.horizontalScroll(rememberScrollState())){(if(arabic)listOf("الموضوع","الصيغة","المؤلف","حالة القراءة")else listOf("Topic","Format","Author","Reading status")).forEachIndexed{i,label->FilterChip(autoMode==i,{onAutoMode(i)},{Text(label)})}}}
     items(shown,key={it.id}) { shelf ->
      var drag by remember { mutableFloatStateOf(0f) }
      Column(Modifier.zIndex(if(drag!=0f) 1f else 0f).graphicsLayer { translationY=drag }) {
       Row(verticalAlignment=Alignment.CenterVertically) {
        Text(shelf.name,Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
        Icon(
         painterResource(R.drawable.ic_aqlam_drag_handle),
         labels.getString(R.string.action_reorder_shelves),
         Modifier.pointerInput(shelf.id,shown,shelfOrder) { detectDragGesturesAfterLongPress(onDragStart={drag=0f},onDragCancel={drag=0f},onDragEnd={
         val current=shelfState.layoutInfo.visibleItemsInfo.firstOrNull{it.key==shelf.id}
         val center=(current?.let{it.offset+it.size/2} ?: 0)+drag
         val target=shelfState.layoutInfo.visibleItemsInfo.filter{item->shown.any{it.id==item.key}}.minByOrNull{abs(it.offset+it.size/2-center)}?.key
         val ids=shown.map{it.id}.toMutableList()
         val from=ids.indexOf(shelf.id);val to=ids.indexOf(target)
         if(from>=0 && to>=0 && from!=to){
          ids.add(to,ids.removeAt(from))
          shelfOrder=ids+shelfOrder.filterNot{it in ids}
          repositories.books.saveShelfOrder(shelfOrder)
         }
         drag=0f
        }){change,amount->change.consume();drag+=amount.y} }.sizeIn(minWidth=48.dp,minHeight=48.dp).padding(12.dp)
        )
        var options by remember { mutableStateOf(false) }
        if(!shelf.id.startsWith("auto:")) Box { TextButton(onClick={options=true},modifier=Modifier.sizeIn(minWidth=56.dp,minHeight=56.dp)) {
         Icon(painterResource(R.drawable.ic_aqlam_more_vert), labels.getString(R.string.action_shelf_options))
        }; DropdownMenu(options,{options=false}) {
         DropdownMenuItem(text={Text(labels.getString(R.string.local_ui_add_books))},onClick={options=false;onChooseBooks(shelf)})
         DropdownMenuItem(text={Text(if(favoriteShelf==shelf.id) { labels.getString(R.string.local_ui_unpin_shelf) } else { labels.getString(R.string.local_ui_favorite_shelf) })},onClick={options=false;onFavoriteShelf(if(favoriteShelf==shelf.id) "" else shelf.id)})
         DropdownMenuItem(text={Text(labels.getString(R.string.local_ui_rename))},onClick={options=false;onRenameShelf(shelf)})
         DropdownMenuItem(text={Text(labels.getString(R.string.local_ui_delete_shelf))},onClick={options=false;onRemoveShelf(shelf)})
        } }
       }
       var shelfSort by remember(shelf.id){mutableIntStateOf(prefs.getInt("sort:"+shelf.id,0))}
       var shelfDesc by remember(shelf.id){mutableStateOf(prefs.getBoolean("desc:"+shelf.id,false))}
       Row(verticalAlignment=Alignment.CenterVertically){
        if(!shelf.id.startsWith("auto:")) TextButton(onClick={onChooseBooks(shelf)}){Text(labels.getString(R.string.local_ui_books))}
        SortChoice(arabic,shelfSort){shelfSort=it;prefs.edit().putInt("sort:"+shelf.id,it).apply()}
        TextButton(onClick={shelfDesc=!shelfDesc;prefs.edit().putBoolean("desc:"+shelf.id,shelfDesc).apply()}){
         val drawable = if (shelfDesc) R.drawable.ic_aqlam_arrow_down else R.drawable.ic_aqlam_arrow_up
         val description = if (shelfDesc) R.string.action_sort_descending else R.string.action_sort_ascending
         Icon(painterResource(drawable), labels.getString(description))
        }
       }
       var customOrder by remember(shelf.id, shelfRevision) {
        mutableStateOf(loadPaths(prefs.getString("bookOrder:" + shelf.id, "[]") ?: "[]"))
       }
       var manual by remember(shelf.id){mutableStateOf(prefs.getBoolean("manualBookOrder:"+shelf.id,false))}
       val members=if(manual)visibleBooks.filter{it.path in shelf.paths}.sortedBy{customOrder.indexOf(it.path).let{n->if(n<0)Int.MAX_VALUE else n}}else orderBooks(visibleBooks.filter { it.path in shelf.paths },shelfSort,shelfDesc)
       if(members.isEmpty()) Text(labels.getString(R.string.local_ui_add_books_from_library))
       val rowState=androidx.compose.foundation.lazy.rememberLazyListState()
       Row(verticalAlignment=Alignment.CenterVertically){FilterChip(manual,{manual=!manual;prefs.edit().putBoolean("manualBookOrder:"+shelf.id,manual).apply()},{Text(labels.getString(R.string.local_ui_manual_order))})}
       LazyRow(state=rowState,horizontalArrangement=Arrangement.spacedBy(10.dp)) { items(members,key={it.path}) { book ->
        var dx by remember{mutableFloatStateOf(0f)}
        Column(Modifier.width(coverSize.dp).zIndex(if(dx!=0f)1f else 0f).graphicsLayer{translationX=dx}){
         if(manual)Icon(
          painterResource(R.drawable.ic_aqlam_drag_handle),
          labels.getString(R.string.action_reorder_books),
          Modifier.fillMaxWidth().heightIn(min = 48.dp).pointerInput(book.path,members){detectDragGesturesAfterLongPress(onDragStart={dx=0f},onDragCancel={dx=0f},onDragEnd={
          val from=members.indexOf(book);val current=rowState.layoutInfo.visibleItemsInfo.firstOrNull{it.key==book.path};val center=(current?.let{it.offset+it.size/2}?:0)+dx*(if(arabic)-1 else 1);val to=rowState.layoutInfo.visibleItemsInfo.minByOrNull{abs(it.offset+it.size/2-center)}?.index?:from
          if(from>=0&&to in members.indices&&from!=to){val ids=members.map{it.path}.toMutableList();ids.add(to,ids.removeAt(from));customOrder=ids+customOrder.filterNot{it in ids};prefs.edit().putString("bookOrder:"+shelf.id,JSONArray(customOrder).toString()).apply()};dx=0f
         }){change,amount->change.consume();dx+=amount.x}}.padding(8.dp))
         BookTile(book,true,opacity,Modifier.fillMaxWidth(),onLong={onBookOptions(book)}){onOpenBook(book)}
        }
       } }
       HorizontalDivider(Modifier.padding(top=12.dp))
      }
     }
    }
}
