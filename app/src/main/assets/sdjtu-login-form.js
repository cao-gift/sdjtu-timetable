(function (path, search, username, password) {
    'use strict';
    const origin = 'https://wwebvpn.sdjtu.edu.cn';
    function atLogin() {
        return window.top === window && location.origin === origin && location.pathname === path &&
            location.search === search && location.href === origin + path + search;
    }
    if (!atLogin()) return 'MANUAL';

    function visible(el) {
        if (!el || !el.getClientRects) return false;
        const style = getComputedStyle(el);
        return el.getClientRects().length > 0 && style.visibility === 'visible' &&
            style.display !== 'none' && el.getBoundingClientRect().width > 0 && el.getBoundingClientRect().height > 0;
    }
    function visibleElements(root, selector) {
        return Array.from(root.querySelectorAll(selector)).filter(visible);
    }
    const lockedPattern = /(?:账号|账户|用户|学号|工号).{0,8}(?:已?锁定|被锁定|冻结|禁用|受限)|锁定\s*\d+\s*(?:分钟|小时|秒)|密码错误次数(?:过多|超限|达到上限)|错误次数(?:过多|超限|达到上限)|尝试次数(?:过多|超限)|登录失败次数过多|account.{0,12}locked/i;
    const wrongCredPattern = /(?:用户名|账号|账户|学号|工号|登录名)?\s*(?:或|\/|、|和|与)?\s*密码(?:输入)?(?:不?正确|错误|有误|不匹配|无效|验证失败|校验失败)|(?:用户名|账号|账户|学号|工号)(?:不存在|无效|有误|错误|不正确)|(?:身份|登录)?认证失败|登录失败.{0,14}(?:密码|账号|用户名|核对|错误|有误)|凭证(?:无效|错误)|Invalid\s+credentials|Bad\s+credentials|Authentication\s+failed/i;
    const captchaTextPattern = /(?:请输入|请先完成|输入)?(?:图形|图片|动态)?(?:验证码|校验码)|(?:验证码|校验码)(?:错误|不正确|有误|已过期|失效|不能为空)/i;
    const captchaAttrPattern = /captcha|kaptcha|vcode|verify[-_]?code|validate[-_]?code|check[-_]?code|auth[-_]?code|img[-_]?code|yzm|验证码|校验码|图形码/i;

    function collectVisibleNoticeTexts() {
        const seen = new Set();
        const texts = [];
        function addText(raw) {
            const text = (raw || '').replace(/\s+/g, ' ').trim();
            if (!text || text.length < 2 || text.length > 260 || seen.has(text)) return;
            seen.add(text);
            texts.push(text);
        }
        const noticeSelector = '[role=alert]:not(:empty),.ant-message-error,.ant-message-notice,.ant-message-notice-content,' +
            '.ant-notification-notice,.ant-alert,.ant-form-explain:not(:empty),.ant-form-item-explain-error:not(:empty),' +
            '.cdk-overlay-container,nz-message,nz-notification,nz-alert,' +
            '[role=dialog],.ant-modal,#msg,#errorMsg,#errormsg,.errors,.error-msg,.login-error,' +
            '[class*=error i]:not(input):not(form),[class*=err i]:not(input):not(form),' +
            '[class*=warn i]:not(input):not(form),[class*=tip i]:not(input):not(form),' +
            '[class*=msg i]:not(input):not(form),[class*=message i]:not(input):not(form),' +
            '[class*=alert i]:not(input):not(form),[class*=notice i]:not(input):not(form),' +
            '[class*=toast i]:not(input):not(form),[class*=fail i]:not(input):not(form)';
        const notices = visibleElements(document, noticeSelector);
        for (let i = 0; i < notices.length; i++) {
            addText(notices[i].innerText || notices[i].textContent);
        }
        // 兜底扫描页面上可见的短文本节点，避免锐捷/Angular 使用自定义类名导致漏判密码错误或锁号提示。
        const body = document.body;
        if (body) {
            const candidates = body.querySelectorAll('p,span,div,li,small,em,strong,b,label');
            for (let i = 0; i < candidates.length; i++) {
                const el = candidates[i];
                if (el.children.length > 2 || el.closest('script,style,noscript,button,select')) continue;
                if (!visible(el)) continue;
                addText(el.innerText || el.textContent);
            }
        }
        return texts;
    }

    function authFailureState(texts) {
        for (let i = 0; i < texts.length; i++) {
            if (lockedPattern.test(texts[i])) return 'LOCKED';
        }
        for (let i = 0; i < texts.length; i++) {
            if (wrongCredPattern.test(texts[i])) return 'WRONG_CREDENTIALS';
        }
        return '';
    }

    function hasCaptcha(texts) {
        const inputs = visibleElements(document, 'input');
        for (let i = 0; i < inputs.length; i++) {
            const el = inputs[i];
            if (el.type === 'hidden') continue;
            const meta = [el.name, el.id, el.className, el.placeholder, el.getAttribute('aria-label')].join(' ');
            if (captchaAttrPattern.test(meta)) return true;
        }
        const imgs = visibleElements(document, 'img');
        for (let i = 0; i < imgs.length; i++) {
            const img = imgs[i];
            const meta = [img.getAttribute('src') || '', img.id, img.className, img.alt].join(' ');
            if (captchaAttrPattern.test(meta)) return true;
        }
        if (visibleElements(document, '[id*=captcha i]:not(input),[class*=captcha i]:not(input),' +
            '[id*=kaptcha i]:not(input),[class*=kaptcha i]:not(input)').length > 0) {
            return true;
        }
        for (let i = 0; i < texts.length; i++) {
            if (captchaTextPattern.test(texts[i])) return true;
        }
        return false;
    }

    function challenge() {
        return visibleElements(document, '[role=dialog],.ant-modal,.ant-notification-notice,.ant-message-error,' +
            '[role=alert]:not(:empty),.ant-form-explain:not(:empty),.ant-form-item-explain-error:not(:empty),' +
            'iframe,input[autocomplete="one-time-code"],input[name*=captcha i],img[src*=captcha i],' +
            '[id*=captcha i]:not(input),[class*=captcha i]:not(input)').length > 0;
    }

    const form = document.getElementById('normalLoginForm');
    const noticeTexts = collectVisibleNoticeTexts();
    const failure = authFailureState(noticeTexts);
    if (failure) return failure;
    if (hasCaptcha(noticeTexts)) return 'CAPTCHA';
    if (challenge()) return 'MANUAL';
    if (!form || document.readyState === 'loading') return 'WAIT';
    const user = form.querySelector('input#nameInput[name=username][autocomplete=username]');
    const pass = form.querySelector('input[type=password]');
    const button = form.querySelector('button#submitBtn');

    function safeForm() {
        if (!atLogin() || !(form instanceof HTMLFormElement) || !form.isConnected ||
            !user || !pass || !button || user.form !== form || pass.form !== form || button.form !== form ||
            !visible(form) || !visible(user) || !visible(pass) || !visible(button) ||
            user.type !== 'text' || user.disabled || pass.disabled || user.readOnly || pass.readOnly ||
            document.baseURI !== origin + path.slice(0, path.lastIndexOf('/') + 1) ||
            form.getAttribute('action') !== 'login' || form.method !== 'post' ||
            (form.target !== '' && form.target !== '_self') ||
            (!form.target && document.querySelector('base[target]:not([target="_self" i]):not([target=""])')) ||
            button.hasAttribute('formaction') || button.hasAttribute('formmethod') || button.hasAttribute('formtarget')) {
            return false;
        }
        // WebVPN rewrites the form.action getter to the original CAS URL on the verified proxy page.
        if (form.action !== origin + path && form.action !== 'https://cas1.sdjtu.edu.cn/cas/login') return false;
        const tabs = visibleElements(document, '[role=tab][aria-selected=true]');
        const fields = visibleElements(form, 'input,select,textarea');
        return tabs.length === 1 && tabs[0].textContent.trim() === '用户名密码' &&
            fields.length === 2 && fields.includes(user) && fields.includes(pass) &&
            button.textContent.replace(/\s+/g, '') === '登录' &&
            !!form.querySelector('input[type=hidden][name=type][value=UsernamePassword]') &&
            !!form.querySelector('input[type=hidden][name=_eventId][value=submit]') &&
            !!form.querySelector('input[type=hidden][name=execution]') && !challenge();
    }

    const inspectOnly = username === null && password === null;
    // Angular may keep the same document while authenticating. Never press its button twice.
    if (form.dataset.lvlvLoginAttempted) return inspectOnly ? 'SUBMITTED' : 'MANUAL';
    if (!safeForm()) return 'MANUAL';
    if (inspectOnly) return 'READY';
    form.dataset.lvlvLoginAttempted = '1';
    function setField(field, value) {
        field.value = value;
        field.dispatchEvent(new Event('input', {bubbles:true}));
        field.dispatchEvent(new Event('change', {bubbles:true}));
    }
    setField(user, username);
    if (!safeForm()) return 'MANUAL';
    setField(pass, password);
    if (!safeForm() || button.disabled || button.classList.contains('disabled') ||
        button.getAttribute('aria-disabled') === 'true') return 'MANUAL';
    button.click();
    return 'SUBMITTED';
})
