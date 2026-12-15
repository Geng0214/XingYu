package com.ai.assistance.operit.ui.main

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bathtub
import androidx.compose.material.icons.filled.Bed
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Pets
import androidx.compose.material.icons.filled.Yard
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.ai.assistance.operit.R
import com.ai.assistance.operit.data.model.CatBreed
import com.ai.assistance.operit.data.model.ChatFailure
import com.ai.assistance.operit.data.model.PetCare
import com.ai.assistance.operit.data.model.RoleEntity
import com.ai.assistance.operit.data.model.RoomPet
import com.ai.assistance.operit.data.model.errorText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

private val linen = Color(0xfffff7e7)
private val walnut = Color(0xff50382c)
private val PetCare.accent get() = when (this) {
    PetCare.FEED -> Color(0xff93461d)
    PetCare.BATH -> Color(0xff1e6864)
    PetCare.REST -> Color(0xff514979)
}
private val PetCare.art get() = when (this) {
    PetCare.FEED -> R.drawable.pet_dining
    PetCare.BATH -> R.drawable.pet_bath
    PetCare.REST -> R.drawable.pet_bedroom
}

private sealed interface PetPage {
    data object Loading : PetPage
    data class Read(val pet: RoomPet?) : PetPage
    data class Error(val message: String) : PetPage
}

@Composable
internal fun HomePage(state: CompanionState, vm: CompanionViewModel) {
    val adoption = rememberSaveableStateHolder()
    var inYard by rememberSaveable { mutableStateOf(false) }
    var room by rememberSaveable { mutableStateOf(PetCare.FEED) }
    val page by produceState<PetPage>(PetPage.Loading, vm) {
        try {
            vm.observePet().collect { value = PetPage.Read(it) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: ChatFailure) {
            value = PetPage.Error(errorText(failure.code))
        } catch (_: Exception) {
            value = PetPage.Error(errorText("STORAGE"))
        }
    }
    Box(Modifier.fillMaxSize().background(linen), contentAlignment = Alignment.Center) {
        when (val current = page) {
            PetPage.Loading -> CircularProgressIndicator(color = walnut)
            is PetPage.Error -> Text(current.message, Modifier.padding(24.dp), color = walnut)
            is PetPage.Read -> {
                val atlas = ImageBitmap.imageResource(R.drawable.pet_kittens)
                val pet = current.pet
                when {
                    inYard -> YardPage(pet, atlas, state.working, vm) { inYard = false }
                    pet == null -> adoption.SaveableStateProvider("adoption") {
                        AdoptKitten(atlas, state, vm) { inYard = true }
                    }
                    else -> PetRooms(pet, atlas, state, vm, room, { room = it }) { inYard = true }
                }
            }
        }
    }
}

@Composable
private fun AdoptKitten(atlas: ImageBitmap, state: CompanionState, vm: CompanionViewModel, onYard: () -> Unit) {
    val working = state.working
    var ownerId by rememberSaveable { mutableStateOf<String?>(null) }
    val owner = state.roles.firstOrNull { it.id == ownerId }
    Image(painterResource(PetCare.FEED.art), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        var breed by rememberSaveable { mutableStateOf(CatBreed.CLOUD) }
        var name by rememberSaveable { mutableStateOf(breed.suggested) }
        Surface(shape = RoundedCornerShape(28.dp), color = linen, contentColor = walnut,
            modifier = Modifier.widthIn(max = 460.dp).fillMaxWidth(), shadowElevation = 6.dp) {
            Column(Modifier.padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("选一只小猫", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CatBreed.entries.forEach { cat ->
                        val picture = remember(atlas, cat) {
                            when (cat) {
                                CatBreed.CLOUD -> BitmapPainter(atlas, IntOffset(0, 215), IntSize(684, 565))
                                CatBreed.SUN -> BitmapPainter(atlas, IntOffset(685, 15), IntSize(590, 737))
                                CatBreed.RAIN -> BitmapPainter(atlas, IntOffset(1276, 134), IntSize(666, 675))
                            }
                        }
                        val chosen = breed == cat
                        Column(
                            Modifier.weight(1f).clip(RoundedCornerShape(18.dp))
                                .background(if (chosen) Color(0xffffdfab) else Color.Transparent)
                                .selectable(chosen, enabled = !working, role = Role.RadioButton) {
                                    if (name == breed.suggested) name = cat.suggested
                                    breed = cat
                                }.padding(6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            val coat = when (cat) {
                                CatBreed.CLOUD -> "额头有星星的白猫"
                                CatBreed.SUN -> "白爪橘猫"
                                CatBreed.RAIN -> "蓝灰白双色猫"
                            }
                            Image(picture, coat, Modifier.fillMaxWidth().aspectRatio(.9f), alignment = Alignment.BottomCenter)
                            Text(cat.suggested, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                        }
                    }
                }
                OutlinedTextField(
                    value = name, onValueChange = { if (it.length <= 12 && it.none(Char::isISOControl)) name = it },
                    label = { Text("小猫的名字") }, enabled = !working, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = walnut, unfocusedTextColor = walnut, cursorColor = walnut,
                        focusedLabelColor = walnut, unfocusedLabelColor = walnut, focusedBorderColor = walnut,
                        unfocusedBorderColor = walnut.copy(alpha = .45f)
                    )
                )
                CoOwner(owner, state, vm, onPick = { ownerId = it?.id })
                Button(onClick = { vm.adoptPet(name.trim(), breed, owner?.scope()) }, enabled = !working && name.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = PetCare.FEED.accent, contentColor = linen),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text("带回家")
                }
            }
        }
        YardButton(onYard, Modifier.padding(top = 16.dp))
    }
}

@Composable
private fun CoOwner(
    owner: RoleEntity?, state: CompanionState, vm: CompanionViewModel,
    onPick: (RoleEntity?) -> Unit, petName: String? = null
) {
    var choosing by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
        .clickable(enabled = !state.working, role = Role.Button, onClickLabel = "选择合养人") { choosing = true }
        .padding(vertical = 3.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (owner != null) PortraitAvatar(owner.name, owner.scope(), vm, 36.dp)
        else Icon(Icons.Default.PersonAdd, null, Modifier.size(36.dp).background(Color(0xfff7dfb6),
            RoundedCornerShape(12.dp)).padding(7.dp), tint = walnut)
        if (petName != null) Text(petName, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(if (owner == null) "选合养人" else "合养 · ${owner.name}",
            if (petName == null) Modifier.weight(1f) else Modifier.fillMaxWidth(.44f),
            style = MaterialTheme.typography.labelMedium, color = walnut.copy(alpha = .83f),
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    if (choosing) {
        fun pick(role: RoleEntity?) {
            choosing = false
            onPick(role)
        }
        AlertDialog(onDismissRequest = { choosing = false }, title = { Text("选择合养人") },
            text = {
                LazyColumn(Modifier.heightIn(max = 360.dp).selectableGroup()) {
                    if (state.roles.isEmpty()) item { Text("在聊天里创建角色后，就能邀请对方一起养猫。") }
                    items(state.roles, key = { it.id }) { role ->
                        val selected = role.id == owner?.id
                        Row(Modifier.fillMaxWidth().selectable(selected, !state.working, Role.RadioButton) {
                            pick(role)
                        }.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            PortraitAvatar(role.name, role.scope(), vm, 40.dp)
                            Text(role.name, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (selected) Icon(Icons.Default.Check, null)
                        }
                    }
                    item {
                        Row(Modifier.fillMaxWidth().selectable(owner == null, !state.working, Role.RadioButton) {
                            pick(null)
                        }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(Icons.Default.Pets, null, Modifier.size(40.dp).padding(6.dp))
                            Text("自己养", Modifier.weight(1f))
                            if (owner == null) Icon(Icons.Default.Check, null)
                        }
                    }
                }
            }, confirmButton = { TextButton(onClick = { choosing = false }) { Text("取消") } })
    }
}

@Composable
private fun PetRooms(
    pet: RoomPet, atlas: ImageBitmap, state: CompanionState, vm: CompanionViewModel,
    room: PetCare, switch: (PetCare) -> Unit, onYard: () -> Unit
) {
    val last = pet.lastTime(room)
    val progress = remember(room) { Animatable(0f) }
    var previous by remember(room) { mutableLongStateOf(last) }
    // 只有数据库写入成功才播放动作。进房间和再次打开页面时不重复演出。
    LaunchedEffect(room, last) {
        if (previous != last) {
            previous = last
            progress.snapTo(0f)
            progress.animateTo(1f, tween(3900, easing = LinearEasing))
        }
    }
    val now by produceState(System.currentTimeMillis(), pet) {
        while (true) {
            value = System.currentTimeMillis()
            delay(30_000)
        }
    }
    val acting = progress.isRunning
    val enabled = !state.working && !acting
    val perform = { vm.careForPet(room) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val rail = if (maxWidth < 460.dp || maxHeight < 380.dp) 76.dp else 88.dp
        PetScene(room, pet, atlas, { progress.value }, enabled, perform, rail) {
            PetBadge(pet, now, state, vm)
        }
        Column(Modifier.align(Alignment.CenterEnd).padding(end = 6.dp, top = 6.dp, bottom = 6.dp)
            .width(rail).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Surface(shape = RoundedCornerShape(24.dp), color = linen.copy(alpha = .96f),
                contentColor = walnut, shadowElevation = 4.dp) {
                Column(Modifier.selectableGroup().padding(4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    PetCare.entries.forEach { RoomTab(it, room, switch, Modifier.fillMaxWidth()) }
                }
            }
            CareButton(room, acting, enabled, perform, Modifier.fillMaxWidth())
        }
        YardButton(onYard, Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp))
    }
}

@Composable
private fun YardButton(onYard: () -> Unit, modifier: Modifier) {
    Button(onClick = onYard, modifier = modifier.heightIn(min = 48.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Color(0xff336047), contentColor = linen),
        elevation = ButtonDefaults.buttonElevation(defaultElevation = 5.dp),
        contentPadding = PaddingValues(horizontal = 26.dp, vertical = 10.dp)) {
        Icon(Icons.Default.Yard, null, Modifier.size(22.dp))
        Spacer(Modifier.width(8.dp))
        Text("小院", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun PetBadge(pet: RoomPet, now: Long, state: CompanionState, vm: CompanionViewModel) {
    Surface(Modifier.widthIn(max = 322.dp).fillMaxWidth(), shape = RoundedCornerShape(22.dp),
        color = linen.copy(alpha = .96f), contentColor = walnut, shadowElevation = 3.dp) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp,
            top = 5.dp, bottom = 11.dp)) {
            CoOwner(state.roles.firstOrNull { it.id == pet.coOwnerId }, state, vm,
                onPick = { vm.choosePetOwner(it?.scope()) }, petName = pet.name)
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                PetCare.entries.forEach { need ->
                    val amount = pet.value(need, now)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${need.need} $amount%", color = need.accent, style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold)
                        LinearProgressIndicator(progress = { amount / 100f },
                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                            color = need.accent, trackColor = need.accent.copy(alpha = .16f))
                    }
                }
            }
        }
    }
}

@Composable
private fun RoomTab(target: PetCare, current: PetCare, switch: (PetCare) -> Unit, modifier: Modifier) {
    val selected = target == current
    val tint = if (selected) linen else walnut
    Column(
        modifier.heightIn(min = 52.dp).clip(RoundedCornerShape(20.dp))
            .background(if (selected) target.accent else Color.Transparent)
            .selectable(selected, role = Role.Tab, onClick = { switch(target) }).padding(vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        val icon = when (target) {
            PetCare.FEED -> Icons.Default.Restaurant
            PetCare.BATH -> Icons.Default.Bathtub
            PetCare.REST -> Icons.Default.Bed
        }
        Icon(icon, null, Modifier.size(20.dp), tint)
        Text(target.room, color = tint, style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
    }
}

@Composable
private fun CareButton(room: PetCare, acting: Boolean, enabled: Boolean, perform: () -> Unit, modifier: Modifier) {
    val label = if (acting) when (room) {
        PetCare.FEED -> "进食中"
        PetCare.BATH -> "洗澡中"
        PetCare.REST -> "休息中"
    } else room.action
    Button(onClick = perform, enabled = enabled, modifier = modifier.heightIn(min = 48.dp),
        colors = ButtonDefaults.buttonColors(containerColor = room.accent, contentColor = Color.White,
            disabledContainerColor = room.accent, disabledContentColor = linen),
        elevation = ButtonDefaults.buttonElevation(defaultElevation = 4.dp),
        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun PetScene(
    room: PetCare, pet: RoomPet, atlas: ImageBitmap, progress: () -> Float,
    enabled: Boolean, perform: () -> Unit, rail: Dp, badge: @Composable () -> Unit
) {
    val phase = rememberInfiniteTransition(label = "小猫").animateFloat(
        initialValue = 0f, targetValue = 1f, label = "呼吸与摇尾",
        animationSpec = infiniteRepeatable(tween(4100, easing = LinearEasing))
    )
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
        // 插画、脚底、家具点击区都以同一张正方形原画定位。宽屏把裁切中心移到地面。
        val side = maxOf(maxWidth, maxHeight)
        val top = (maxHeight - side) * .72f
        val height = minOf(side * .265f, maxHeight * .405f, (maxWidth - rail * 2).coerceAtLeast(72.dp) * .82f)
        val width = height * (166f / 137f)
        val waterLine = .72f
        val catTop = top + when (room) {
            PetCare.FEED -> side * .722f - height * (121f / 137f)
            PetCare.BATH -> side * .732f - height * waterLine
            PetCare.REST -> side * .753f - height * (121f / 137f)
        }
        Image(painterResource(room.art), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
            alignment = BiasAlignment(0f, .44f))
        RoomKitten(atlas, pet.breed, room, { phase.value }, progress,
            Modifier.align(Alignment.TopCenter).offset(y = catTop)
                .size(width, height).drawWithContent {
                    if (room == PetCare.BATH) {
                        // 猫爪和尾巴在水下，浴缸前沿仍能完整显示。
                        clipRect(bottom = size.height * waterLine) { this@drawWithContent.drawContent() }
                    } else drawContent()
                })
        // 物件和文字按钮触发同一个动作，朗读服务只公布一次这个操作。
        val targetHeight = minOf(side * .23f, maxHeight * .38f).coerceAtLeast(48.dp)
        Box(Modifier.align(Alignment.TopCenter).offset(y = top + side * .75f - targetHeight * .5f)
            .size(minOf(side * .60f, maxWidth), targetHeight).clearAndSetSemantics { }
            .clickable(enabled = enabled, onClick = perform))
        // 窄屏留出右边房间键的宽度，宽屏将状态牌居中对齐猫耳。
        val freeWidth = (maxWidth - rail - 20.dp).coerceAtLeast(0.dp)
        val badgeWidth = minOf(322.dp, freeWidth)
        val shift = ((maxWidth - badgeWidth) / 2 - rail - 12.dp).coerceAtMost(0.dp)
        Box(Modifier.align(Alignment.TopCenter).offset(x = shift).width(badgeWidth)
            .height((catTop - 4.dp).coerceAtLeast(0.dp)).padding(vertical = 4.dp),
            contentAlignment = Alignment.BottomCenter) { badge() }
    }
}
