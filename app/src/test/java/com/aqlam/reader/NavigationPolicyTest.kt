package com.aqlam.reader
import org.junit.Assert.*
import org.junit.Test
class NavigationPolicyTest{
 @Test fun readerFirst(){for(tab in 0..4)assertEquals(BackAction.CLOSE_READER,NavigationPolicy.back(true,tab))}
 @Test fun everySecondaryTabReturnsHome(){for(tab in 1..4)assertEquals(BackAction.HOME,NavigationPolicy.back(false,tab))}
 @Test fun homeConfirmsExit(){assertEquals(BackAction.CONFIRM_EXIT,NavigationPolicy.back(false,0))}
 @Test fun ignoreDuplicateBackWhileReturning(){assertEquals(BackAction.IGNORE,NavigationPolicy.back(false,0,true))}
}
