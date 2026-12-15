package com.ai.assistance.operit.ui.main

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import com.ai.assistance.operit.data.model.YardItem

@Composable internal fun YardItemPicture(item:YardItem,modifier:Modifier) {
    Canvas(modifier){withTransform({scale(size.width/32,size.height/32,pivot=Offset.Zero)}){YardPictures.run {item(item)}}}
}
private object YardPictures {
    private val ink=Color(0xFF3E493C)
    private val cream=Color(0xFFF7EAC7)
    private val green=Color(0xFF668A4A)
    private val gold=Color(0xFFE3B453)
    private val wood=Color(0xFF946044)
    private val red=Color(0xFFD97760)
    private val blue=Color(0xFF79A7AB)
    private fun DrawScope.p(c:Color,x:Int,y:Int,w:Int,h:Int)=drawRect(c,Offset(x.toFloat(),y.toFloat()),Size(w.toFloat(),h.toFloat()))
    private fun DrawScope.box(c:Color,x:Int,y:Int,w:Int,h:Int){p(ink,x,y,w,h);p(c,x+2,y+2,w-4,h-4)}
    fun DrawScope.item(item:YardItem) {
        when(item) {
            YardItem.CARROT->{p(green,13,3,4,8);p(green,6,3,7,4);p(green,17,1,7,4);p(wood,9,11,15,7);p(Color(0xFFF0A14C),10,10,13,7);p(Color(0xFFDA8740),12,17,9,6);p(Color(0xFFDA8740),14,23,5,4);p(cream,12,12,3,2)}
            YardItem.TOMATO,YardItem.BERRY->{val c=if(item==YardItem.TOMATO)red else Color(0xFF9E607A);p(ink,6,10,21,14);p(c,4,12,24,10);p(c,8,7,16,20);p(green,13,4,4,7);p(green,9,7,14,3);p(cream,9,12,4,3)}
            YardItem.COTTON->{p(green,14,17,4,13);p(green,7,25,9,3);p(green,18,22,8,3);p(Color(0xFFD9CBA7),5,8,23,14);p(cream,6,5,10,16);p(cream,14,3,11,17);p(Color(0xFFFFF8E2),10,7,13,12)}
            YardItem.CLOTH->{box(blue,4,8,23,20);box(cream,8,5,20,18);p(blue,12,9,12,2);p(blue,12,14,12,2);p(gold,20,7,3,13)}
            YardItem.CARROT_SOUP,YardItem.TOMATO_SOUP,YardItem.SALAD->{p(ink,4,12,24,12);p(cream,6,14,20,11);p(if(item==YardItem.SALAD)green else if(item==YardItem.CARROT_SOUP)gold else red,6,10,20,8);p(cream,4,17,24,3);p(green,10,11,4,3);p(gold,20,12,3,2)}
            YardItem.WOOD->{box(wood,4,12,24,13);p(gold,6,14,5,9);p(gold,24,14,2,9);p(cream,13,15,8,2);p(wood,7,8,20,5)}
            YardItem.STONE->{p(ink,5,13,24,14);p(Color(0xFF8B9488),8,7,17,19);p(Color(0xFFADB6A0),6,13,22,11);p(cream,11,10,9,3)}
            YardItem.FISH,YardItem.GRILLED_FISH->{val c=if(item==YardItem.FISH)blue else gold;p(ink,5,13,23,10);p(c,3,12,5,13);p(c,9,9,15,16);p(c,23,13,6,8);p(cream,12,12,9,3);p(ink,24,14,2,2);if(item==YardItem.GRILLED_FISH){p(wood,14,17,2,7);p(wood,19,17,2,7)}}
            YardItem.BERRY_JAM->{box(red,8,9,17,20);p(wood,7,4,19,7);p(cream,10,15,13,8);p(red,14,17,5,4)}
        }
    }
}
