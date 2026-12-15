(() => {
    'use strict';
    const page = window.StarPage;
    const {node, icon, clock, petPanel, open, entrance, reveal, setupTheme} = window.StarKit;
    const el = (id) => document.getElementById(id);
    const sheet = el('sheet');
    const backdrop = el('sheet-backdrop');
    let latest = null;
    let openedRoleId = null;

    const fillSheet = (role, today) => {
        const avatar = el('sheet-avatar');
        avatar.textContent = role.initial;
        avatar.style.setProperty('--role-accent', role.accent);
        el('sheet-name').textContent = role.name;
        el('sheet-time').textContent = role.previewAt === null ? '还没有消息' : clock(role.previewAt, today);
        el('sheet-preview').textContent = role.hasChat
            ? (role.preview === '' ? '这个角色还没有发过消息。' : role.preview)
            : '这个角色还没有聊天记录。';
        const actions = el('sheet-actions');
        actions.replaceChildren();
        if (role.hasChat) {
            const enter = node('button', 'pill', '进入对话');
            enter.type = 'button';
            enter.addEventListener('click', () => open(`chat:${role.id}`));
            actions.append(enter);
        }
        const close = node('button', 'pill pill-ghost', '关闭');
        close.type = 'button';
        close.addEventListener('click', closeSheet);
        actions.append(close);
    };

    const restoreFocus = (roleId) => {
        const card = Array.from(document.querySelectorAll('.card')).find((element) => element.dataset.roleId === roleId);
        if (card !== undefined) card.focus();
        else el('hero-title').focus();
    };

    const openSheet = (roleId) => {
        openedRoleId = roleId;
        fillSheet(latest.roles.find((role) => role.id === roleId), latest.today);
        sheet.hidden = false;
        backdrop.hidden = false;
        sheet.setAttribute('data-state', 'open');
        backdrop.setAttribute('data-state', 'open');
        el('sheet-close').focus();
    };

    const closeSheet = () => {
        const roleId = openedRoleId;
        openedRoleId = null;
        sheet.setAttribute('data-state', 'closing');
        backdrop.setAttribute('data-state', 'closing');
        setTimeout(() => {
            sheet.hidden = true;
            backdrop.hidden = true;
        }, 160);
        restoreFocus(roleId);
    };

    const card = (role, today) => {
        const avatar = node('span', 'avatar card-avatar', role.initial);
        avatar.style.setProperty('--role-accent', role.accent);
        const children = [
            node('span', 'card-tile', [avatar]),
            node('span', 'card-title', role.name),
            node('span', 'card-desc', role.hasChat ? (role.preview === '' ? '还没有消息' : role.preview) : '还没有聊天')
        ];
        if (role.previewAt !== null) children.push(node('span', 'card-meta', clock(role.previewAt, today)));
        const button = node('button', 'card', children);
        button.type = 'button';
        button.dataset.roleId = role.id;
        button.addEventListener('click', () => openSheet(role.id));
        return button;
    };

    const render = (data) => {
        latest = data;
        const count = data.roles.length;
        el('roles-count').textContent = String(count);
        el('hero-lede').textContent = count > 0
            ? `共 ${count} 位角色。点开一张卡片，看看最近的一句话。`
            : '还没有角色。新建一个角色后，这里会出现它的卡片。';
        const host = el('cards');
        host.replaceChildren();
        if (count === 0) host.append(node('p', 'empty', '还没有角色。'));
        else data.roles.forEach((role) => host.append(card(role, data.today)));
        el('pet').replaceChildren(petPanel(data.pet, data.today));
        // 列表整体重建后旧卡片已不在文档里，弹层里的内容也随新数据过期，所以推送到达时直接收起。
        if (openedRoleId !== null) closeSheet();
        entrance();
        reveal();
    };

    el('sheet-close').append(icon('close', 18));
    el('sheet-close').addEventListener('click', closeSheet);
    backdrop.addEventListener('click', closeSheet);
    document.addEventListener('keydown', (event) => {
        if (event.key === 'Escape' && openedRoleId !== null) closeSheet();
    });
    sheet.addEventListener('keydown', (event) => {
        if (event.key !== 'Tab') return;
        const items = Array.from(sheet.querySelectorAll('button'));
        const first = items[0];
        const last = items[items.length - 1];
        if (event.shiftKey && document.activeElement === first) {
            event.preventDefault();
            last.focus();
        } else if (!event.shiftKey && document.activeElement === last) {
            event.preventDefault();
            first.focus();
        }
    });

    document.querySelectorAll('[data-open]').forEach((button) => {
        button.addEventListener('click', () => open(button.dataset.open));
    });

    setupTheme(el('theme'), 'night');
    page.subscribe(render);
    page.ready().then(render);
    document.addEventListener('visibilitychange', () => {
        if (!document.hidden) page.refresh().then(render);
    });
})();
