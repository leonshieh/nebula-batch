// 管理员 token 只存 sessionStorage：关掉标签页即失效，不写 localStorage 长期留痕
const KEY = 'nb_admin_token';

export function getAdminToken() {
  try {
    return sessionStorage.getItem(KEY) || '';
  } catch (e) {
    return '';
  }
}

export function setAdminToken(value) {
  try {
    if (value) sessionStorage.setItem(KEY, value);
    else sessionStorage.removeItem(KEY);
  } catch (e) {
    // 隐私模式下 sessionStorage 可能不可用，忽略
  }
}

export function clearAdminToken() {
  try {
    sessionStorage.removeItem(KEY);
  } catch (e) {
    // 忽略
  }
}
