/*
 * 页面插件共用的小工具：节点搭建、图标、时间、提示条、入场与滚动动效、昼夜切换。
 * 所有文本都经 textContent 写入，图标是内联 SVG，页面不引用任何外部资源。
 */
(() => {
    'use strict';

    const SVG_NS = 'http://www.w3.org/2000/svg';
    const WEEKDAYS = ['星期日', '星期一', '星期二', '星期三', '星期四', '星期五', '星期六'];
    // 宿主的 validatePlanner 只接受这三种 kind，页面拿到的条目不会超出这张表。
    const KIND_LABELS = {event: '日程', task: '待办', anniversary: '纪念日'};
    // 24×24 线性图标，路径为本项目自行绘制。
    const ICONS = {
        sun: ['M12 8a4 4 0 1 0 0 8 4 4 0 0 0 0-8Z', 'M12 2v2', 'M12 20v2', 'M2 12h2', 'M20 12h2', 'M4.9 4.9l1.4 1.4', 'M17.7 17.7l1.4 1.4', 'M4.9 19.1l1.4-1.4', 'M17.7 6.3l1.4-1.4'],
        moon: ['M20 14.5A8 8 0 0 1 9.5 4a8 8 0 1 0 10.5 10.5Z'],
        arrow: ['M5 12h14', 'M13 6l6 6-6 6'],
        chevron: ['M6 9l6 6 6-6'],
        close: ['M6 6l12 12', 'M18 6L6 18']
    };

    // content 是字符串时写入 textContent，是数组时依次追加子节点。
    const node = (tag, className, content) => {
        const created = document.createElement(tag);
        created.className = className;
        if (typeof content === 'string') created.textContent = content;
        else content.forEach((child) => created.appendChild(child));
        return created;
    };

    const icon = (name, size) => {
        const svg = document.createElementNS(SVG_NS, 'svg');
        svg.setAttribute('viewBox', '0 0 24 24');
        svg.setAttribute('width', String(size));
        svg.setAttribute('height', String(size));
        svg.setAttribute('fill', 'none');
        svg.setAttribute('stroke', 'currentColor');
        svg.setAttribute('stroke-width', '1.6');
        svg.setAttribute('stroke-linecap', 'round');
        svg.setAttribute('stroke-linejoin', 'round');
        svg.setAttribute('aria-hidden', 'true');
        ICONS[name].forEach((d) => {
            const path = document.createElementNS(SVG_NS, 'path');
            path.setAttribute('d', d);
            svg.appendChild(path);
        });
        return svg;
    };

    const pad = (value) => String(value).padStart(2, '0');

    // 宿主给的时间都是毫秒时间戳，today 是 "YYYY-MM-DD"；当天的显示时刻，其余显示月日。
    const clock = (epoch, today) => {
        const at = new Date(epoch);
        const day = `${at.getFullYear()}-${pad(at.getMonth() + 1)}-${pad(at.getDate())}`;
        return day === today ? `${pad(at.getHours())}:${pad(at.getMinutes())}` : `${pad(at.getMonth() + 1)}-${pad(at.getDate())}`;
    };

    const weekdayOf = (today) => {
        const [year, month, day] = today.split('-').map(Number);
        return WEEKDAYS[new Date(year, month - 1, day).getDay()];
    };

    // 宠物面板：pet 为 null 时返回空状态节点，数值条宽度取宿主算好的百分比。
    const petPanel = (pet, today) => {
        if (pet === null) return node('p', 'empty', '还没有领养宠物。到家园领养一只。');
        const panel = node('div', '', [
            node('div', 'pet-head', [node('span', 'pet-name', pet.name)])
        ]);
        pet.needs.forEach((need) => {
            const fill = node('span', 'need-fill', '');
            fill.style.width = `${need.value}%`;
            panel.append(node('div', 'need', [
                node('span', 'need-label', need.label),
                node('span', 'need-track', [fill]),
                node('span', 'need-value', String(need.value))
            ]));
        });
        panel.append(node('p', 'pet-note', pet.lastCareAt === null
            ? '还没有照顾记录。'
            : `上次照顾：${clock(pet.lastCareAt, today)}`));
        return panel;
    };

    let statusTimer = 0;

    const say = (text) => {
        const box = document.getElementById('status');
        box.textContent = text;
        box.setAttribute('data-visible', 'true');
        clearTimeout(statusTimer);
        statusTimer = setTimeout(() => box.setAttribute('data-visible', 'false'), 2600);
    };

    const open = (target) => {
        window.StarPage.open(target).catch((error) => {
            console.error('打开入口失败', target, error);
            say('这个入口现在打不开。');
        });
    };

    // 首次渲染时给带 data-enter 的元素挂上入场动画并错开时间；宿主推送新数据时不再重播。
    let entered = false;

    const entrance = () => {
        if (entered) return;
        entered = true;
        document.querySelectorAll('[data-enter]').forEach((element, index) => {
            element.style.setProperty('--enter-index', String(index));
            element.classList.add('enter');
        });
    };

    let observer = null;

    // 每次渲染后都要重新观察：列表节点会被整体替换，旧节点的观察记录随之失效。
    const reveal = () => {
        if (observer === null) {
            observer = new IntersectionObserver((entries) => {
                entries.forEach((entry) => {
                    if (!entry.isIntersecting) return;
                    entry.target.setAttribute('data-in-view', '');
                    observer.unobserve(entry.target);
                });
            }, {rootMargin: '0px 0px -8% 0px'});
        }
        document.querySelectorAll('[data-reveal]').forEach((element) => observer.observe(element));
    };

    // mode 是插件在目录里声明的默认外观：day 用浅色，night 用深色；按钮可以在两者之间切换。
    const setupTheme = (button, mode) => {
        const apply = (theme) => {
            document.documentElement.setAttribute('data-theme', theme);
            button.replaceChildren(icon(theme === 'dark' ? 'sun' : 'moon', 18));
            button.setAttribute('aria-label', theme === 'dark' ? '切换到浅色' : '切换到深色');
        };
        apply(mode === 'night' ? 'dark' : 'light');
        button.addEventListener('click', () => {
            apply(document.documentElement.getAttribute('data-theme') === 'dark' ? 'light' : 'dark');
        });
    };

    window.StarKit = {node, icon, pad, clock, weekdayOf, petPanel, say, open, entrance, reveal, setupTheme, KIND_LABELS};
})();
