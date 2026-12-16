package com.aqlam.reader
internal enum class BackAction{CLOSE_READER,HOME,CONFIRM_EXIT,IGNORE}
internal object NavigationPolicy{
 fun back(readerOpen:Boolean,currentTab:Int,transitioning:Boolean=false):BackAction=when{
  readerOpen->BackAction.CLOSE_READER
  transitioning->BackAction.IGNORE
  currentTab!=0->BackAction.HOME
  else->BackAction.CONFIRM_EXIT
 }
}
