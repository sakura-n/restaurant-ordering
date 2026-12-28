const state = {
  categories: [], dishes: [], activeCategory: "", cart: new Map(),
  adminKey: sessionStorage.getItem("menu-admin-key") || "", manage: false,
};
const FALLBACK_IMAGE = "https://images.unsplash.com/photo-1546069901-ba9599a7e63c?auto=format&fit=crop&w=900&q=85";
const $ = (selector) => document.querySelector(selector);
const escapeHtml = (value = "") => String(value).replace(/[&<>"']/g, (char) => ({
  "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;",
}[char]));
let toastTimer;

async function api(url, options = {}) {
  const headers = { ...(options.body instanceof FormData ? {} : { "Content-Type": "application/json" }), ...options.headers };
  if (state.adminKey) headers["X-Admin-Key"] = state.adminKey;
  const response = await fetch(url, { ...options, headers });
  let payload;
  try { payload = await response.json(); } catch { throw new Error("服务器响应无效，请稍后重试"); }
  if (!response.ok) throw new Error(payload.message || `请求失败（${response.status}）`);
  if (payload && Object.hasOwn(payload, "success")) {
    if (!payload.success) throw new Error(payload.message || "操作失败");
    return payload.data;
  }
  return payload;
}

function showToast(message) {
  const node = $("#toast");
  node.textContent = message;
  node.classList.add("visible");
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => node.classList.remove("visible"), 2600);
}

async function loadMenu() {
  try {
    const menu = await api("/api/menu");
    state.categories = menu.categories || [];
    state.dishes = menu.dishes || [];
    render();
  } catch (error) {
    $("#dish-grid").innerHTML = `<div class="load-error">${escapeHtml(error.message)}<button id="retry-load" class="outline-button">重新加载</button></div>`;
    $("#retry-load").addEventListener("click", loadMenu);
  }
}

function render() {
  const categoryNames = state.categories.map((category) => category.name);
  if (!categoryNames.includes(state.activeCategory)) state.activeCategory = categoryNames[0] || "";
  $("#categories").innerHTML = categoryNames.map((name) =>
    `<button class="category-chip ${name === state.activeCategory ? "active" : ""}" data-category="${escapeHtml(name)}">${escapeHtml(name)}</button>`,
  ).join("");
  $("#categories").querySelectorAll("[data-category]").forEach((button) => {
    button.addEventListener("click", () => { state.activeCategory = button.dataset.category; render(); });
  });
  const visible = state.dishes.filter((dish) => dish.category === state.activeCategory);
  $("#section-title").textContent = state.activeCategory || "菜单";
  $("#filtered-count").textContent = `${visible.length} 道`;
  $("#dish-count").textContent = `${state.dishes.length} 道家常美味`;
  $("#empty-state").classList.toggle("hidden", visible.length > 0);
  $("#empty-state p").textContent = state.categories.length ? "这个分类还没有菜品" : "先添加一个菜单分类";
  $("#empty-add").textContent = state.categories.length ? "添加第一道菜" : "添加大类";
  $("#dish-grid").innerHTML = visible.map((dish) => {
    const qty = state.cart.get(dish.id) || 0;
    return `<article class="dish-card">
      <button class="dish-image" data-detail="${dish.id}" aria-label="查看${escapeHtml(dish.name)}详情">
        <img src="${escapeHtml(dish.imageUrl || FALLBACK_IMAGE)}" alt="${escapeHtml(dish.name)}" loading="lazy" onerror="this.src='${FALLBACK_IMAGE}'">
        ${dish.difficulty ? `<span class="photo-badge">${escapeHtml(dish.difficulty)}</span>` : ""}
        <span class="photo-category">${escapeHtml(dish.category)}</span>
      </button>
      <div class="dish-info" data-detail="${dish.id}">
        <div class="dish-title-row"><h3>${escapeHtml(dish.name)}</h3><span class="dish-time">${escapeHtml(dish.cookingTime || "现做")}</span></div>
        <p class="dish-desc">${escapeHtml(dish.description || "用心烹制，家常好味道")}</p>
        <div class="dish-bottom"><span class="dish-note">点击查看做法与食材</span>
          <div class="quantity-control">${qty ? `<button class="quantity-button minus" data-qty="${dish.id}" data-change="-1">−</button><span class="quantity-number">${qty}</span>` : ""}
            <button class="quantity-button plus" data-qty="${dish.id}" data-change="1" aria-label="添加${escapeHtml(dish.name)}">＋</button></div>
        </div>
      </div>
      ${state.manage ? `<button class="delete-dish" data-delete-dish="${dish.id}">删除菜品</button>` : ""}
    </article>`;
  }).join("");
  $("#dish-grid").querySelectorAll("[data-detail]").forEach((button) => button.addEventListener("click", () => openDishDetail(Number(button.dataset.detail))));
  $("#dish-grid").querySelectorAll("[data-qty]").forEach((button) => button.addEventListener("click", (event) => {
    event.stopPropagation();
    changeQuantity(Number(button.dataset.qty), Number(button.dataset.change));
  }));
  $("#dish-grid").querySelectorAll("[data-delete-dish]").forEach((button) => button.addEventListener("click", () => deleteDish(Number(button.dataset.deleteDish))));
  $("#manage-panel").classList.toggle("hidden", !state.manage);
  $("#manage-toggle").textContent = state.manage ? "完成" : "管理菜单";
  renderCartBar();
}

function changeQuantity(id, amount) {
  const next = (state.cart.get(id) || 0) + amount;
  if (next <= 0) state.cart.delete(id); else state.cart.set(id, next);
  render();
  if ($("#modal-root").querySelector(".detail-sheet")) openDishDetail(id);
}

function modal(content, extraClass = "") {
  $("#modal-root").innerHTML = `<div class="modal-mask" data-close><section class="sheet ${extraClass}" role="dialog" aria-modal="true">${content}</section></div>`;
  $("#modal-root").querySelector("[data-close]").addEventListener("click", (event) => {
    if (event.target === event.currentTarget) closeModal();
  });
  $("#modal-root").querySelectorAll("[data-dismiss]").forEach((button) => button.addEventListener("click", closeModal));
}

function closeModal() { $("#modal-root").innerHTML = ""; }

function openDishDetail(id) {
  const dish = state.dishes.find((item) => item.id === id);
  if (!dish) return;
  modal(`<div class="detail-cover-wrap"><img class="detail-cover" src="${escapeHtml(dish.imageUrl || FALLBACK_IMAGE)}" alt="${escapeHtml(dish.name)}"><button class="detail-close" data-dismiss aria-label="关闭">×</button><span class="detail-category">${escapeHtml(dish.category)} · ${escapeHtml(dish.cookingTime || "现做")}</span></div>
    <div class="detail-content"><div class="detail-title-row"><div><h2>${escapeHtml(dish.name)}</h2><p>${escapeHtml(dish.description || "用心烹制，家常好味道")}</p></div></div>
      <div class="recipe-section"><h3>✳　所需材料 <small>INGREDIENTS</small></h3>${dish.ingredients?.length ? `<div class="ingredient-list">${dish.ingredients.map((item) => `<span>${escapeHtml(item)}</span>`).join("")}</div>` : `<p class="muted">暂无材料信息</p>`}</div>
      <div class="recipe-section"><h3>◷　烹饪做法 <small>HOW TO COOK</small></h3>${dish.steps?.length ? `<ol class="step-list">${dish.steps.map((item) => `<li>${escapeHtml(item)}</li>`).join("")}</ol>` : `<p class="muted">暂无做法信息</p>`}</div>
      <button id="detail-add" class="primary-button detail-add">加入购物车</button>
    </div>`, "detail-sheet");
  $("#detail-add").addEventListener("click", () => { changeQuantity(id, 1); closeModal(); });
}

function requireAdmin() {
  if (state.adminKey) { state.manage = !state.manage; render(); return; }
  modal(`<div class="sheet-heading"><div><span class="sheet-kicker">ADMIN ACCESS</span><h2>管理员登录</h2></div><button class="close-button" data-dismiss>×</button></div>
    <p class="muted">请输入网站管理员密码。密码仅在此浏览器会话中保存。</p>
    <label class="field-label" for="admin-password">管理密码</label><input id="admin-password" class="text-input" type="password" autocomplete="current-password" placeholder="输入管理密码">
    <button id="admin-login" class="primary-button wide-button">验证并进入管理</button>`, "small-sheet");
  $("#admin-password").focus();
  $("#admin-login").addEventListener("click", async () => {
    const password = $("#admin-password").value;
    if (!password) return showToast("请输入管理密码");
    try {
      await api("/api/admin/session", { method: "POST", body: JSON.stringify({ password }) });
      state.adminKey = password;
      sessionStorage.setItem("menu-admin-key", password);
      state.manage = true;
      closeModal();
      render();
    } catch (error) { showToast(error.message); }
  });
}

function openCategoryForm() {
  modal(`<div class="sheet-heading"><div><span class="sheet-kicker">MENU EDITOR</span><h2>添加大类</h2></div><button class="close-button" data-dismiss>×</button></div>
    <label class="field-label" for="category-name">大类名称</label><input id="category-name" class="text-input" maxlength="40" placeholder="例如：汤品、凉菜">
    <button id="save-category" class="primary-button wide-button">添加分类</button>
    <div class="category-management">${state.categories.map((category) => `<div>${escapeHtml(category.name)}<button data-remove-category="${category.id}">删除</button></div>`).join("")}</div>`, "small-sheet");
  $("#save-category").addEventListener("click", async () => {
    const name = $("#category-name").value.trim();
    if (!name) return showToast("请填写大类名称");
    try {
      await api("/api/categories", { method: "POST", body: JSON.stringify({ name }) });
      state.activeCategory = name;
      closeModal();
      await loadMenu();
    } catch (error) { showToast(error.message); }
  });
  $("#modal-root").querySelectorAll("[data-remove-category]").forEach((button) => button.addEventListener("click", async () => {
    if (!confirm("确定删除这个大类吗？分类下必须没有菜品。")) return;
    try {
      await api(`/api/categories/${button.dataset.removeCategory}`, { method: "DELETE" });
      closeModal(); await loadMenu();
    } catch (error) { showToast(error.message); }
  }));
}

function openDishForm() {
  if (!state.categories.length) return showToast("请先添加一个大类");
  modal(`<div class="sheet-heading"><div><span class="sheet-kicker">MENU EDITOR</span><h2>添加一道菜</h2></div><button class="close-button" data-dismiss>×</button></div>
    <div class="form-scroll">
      <label class="field-label" for="dish-name">菜品名称 <i>*</i></label><input id="dish-name" class="text-input" maxlength="80" placeholder="例如：鱼香肉丝">
      <label class="field-label" for="dish-category">所属大类</label><select id="dish-category" class="text-input">${state.categories.map((category) => `<option value="${category.id}" ${state.activeCategory === category.name ? "selected" : ""}>${escapeHtml(category.name)}</option>`).join("")}</select>
      <label class="field-label" for="dish-time">预计制作时间</label><input id="dish-time" class="text-input" maxlength="40" placeholder="例如：约 20 分钟">
      <label class="field-label" for="dish-difficulty">菜品标签 / 难度</label><input id="dish-difficulty" class="text-input" maxlength="30" placeholder="例如：招牌菜、简单">
      <label class="field-label" for="dish-image">菜品图片</label><div class="image-row"><input id="dish-image" class="text-input" placeholder="图片链接，或从相册选择"><label class="upload-button">选择图片<input id="dish-file" type="file" accept="image/jpeg,image/png,image/webp"></label></div>
      <div class="ai-field"><div><label class="field-label">做法与食材</label><small>输入菜名后，可由 AI 推荐食材和做法</small></div><button id="ai-recipe" class="ai-button">✦ AI 生成</button></div>
      <label class="field-label" for="dish-ingredients">所需材料 <small>（每行一种，含用量）</small></label><textarea id="dish-ingredients" class="text-area" rows="5" placeholder="五花肉 200g&#10;青椒 1 个&#10;蒜 2 瓣"></textarea>
      <label class="field-label" for="dish-steps">烹饪做法 <small>（每行一步）</small></label><textarea id="dish-steps" class="text-area" rows="6" placeholder="食材洗净切好&#10;热锅下油，炒香配料&#10;加入主料翻炒至熟"></textarea>
      <label class="field-label" for="dish-description">菜品介绍</label><input id="dish-description" class="text-input" maxlength="200" placeholder="一句话介绍这道菜">
      <button id="save-dish" class="primary-button wide-button">保存菜品</button>
    </div>`, "form-sheet");
  $("#dish-file").addEventListener("change", async (event) => {
    const file = event.target.files[0];
    if (!file) return;
    const formData = new FormData(); formData.append("file", file);
    try {
      const path = await api("/api/uploads", { method: "POST", body: formData });
      $("#dish-image").value = path;
    } catch (error) { showToast(error.message); }
  });
  $("#ai-recipe").addEventListener("click", async () => {
    const name = $("#dish-name").value.trim();
    if (!name) return showToast("请先填写菜品名称");
    const button = $("#ai-recipe");
    button.disabled = true; button.textContent = "正在生成…";
    try {
      const result = await api("/api/recipes/suggest", {
        method: "POST",
        body: JSON.stringify({ name, category: $("#dish-category").selectedOptions[0].textContent }),
      });
      $("#dish-ingredients").value = (result.ingredients || []).join("\n");
      $("#dish-steps").value = (result.steps || []).map((step, index) => `${index + 1}. ${step}`).join("\n");
      $("#dish-time").value = result.cookingTime || "";
      $("#dish-difficulty").value = result.difficulty || "";
      showToast("食材和做法已生成");
    } catch (error) { showToast(error.message); }
    finally { button.disabled = false; button.textContent = "✦ AI 生成"; }
  });
  $("#save-dish").addEventListener("click", async () => {
    const name = $("#dish-name").value.trim();
    if (!name) return showToast("请填写菜品名称");
    const lines = (selector) => $(selector).value.split(/\n|,/).map((line) => line.trim().replace(/^\d+[.、]\s*/, "")).filter(Boolean);
    const payload = {
      categoryId: Number($("#dish-category").value), name,
      imageUrl: $("#dish-image").value.trim(),
      description: $("#dish-description").value.trim(),
      ingredients: lines("#dish-ingredients"), steps: lines("#dish-steps"),
      cookingTime: $("#dish-time").value.trim(), difficulty: $("#dish-difficulty").value.trim(),
    };
    try {
      await api("/api/dishes", { method: "POST", body: JSON.stringify(payload) });
      closeModal(); await loadMenu(); showToast("菜品已添加");
    } catch (error) { showToast(error.message); }
  });
}

async function deleteDish(id) {
  const dish = state.dishes.find((item) => item.id === id);
  if (!dish || !confirm(`确定删除「${dish.name}」吗？`)) return;
  try {
    await api(`/api/dishes/${id}`, { method: "DELETE" });
    state.cart.delete(id); await loadMenu();
  } catch (error) { showToast(error.message); }
}

function openCart() {
  const lines = state.dishes.filter((dish) => state.cart.has(dish.id));
  modal(`<div class="sheet-heading"><div><span class="sheet-kicker">YOUR SELECTION</span><h2>已选菜品</h2></div><button class="close-button" data-dismiss>×</button></div>
    <div class="cart-items">${lines.length ? lines.map((dish) => `<div class="cart-item"><img src="${escapeHtml(dish.imageUrl || FALLBACK_IMAGE)}" alt=""><div class="cart-item-copy"><strong>${escapeHtml(dish.name)}</strong><small>${escapeHtml(dish.category)}</small></div><div class="quantity-control"><button class="quantity-button minus" data-cart-change="${dish.id}" data-change="-1">−</button><b>${state.cart.get(dish.id)}</b><button class="quantity-button plus" data-cart-change="${dish.id}" data-change="1">＋</button></div></div>`).join("") : `<p class="muted center">购物车还是空的</p>`}</div>
    <div class="cart-footer"><span>已选 <strong>${cartCount()} 件</strong></span><button id="submit-order" class="primary-button">确认下单</button></div>`, "cart-sheet");
  $("#modal-root").querySelectorAll("[data-cart-change]").forEach((button) => button.addEventListener("click", () => {
    changeQuantity(Number(button.dataset.cartChange), Number(button.dataset.change));
    openCart();
  }));
  $("#submit-order").addEventListener("click", submitOrder);
}

function cartCount() {
  return [...state.cart.values()].reduce((sum, quantity) => sum + quantity, 0);
}

async function submitOrder() {
  if (!state.cart.size) return showToast("请先选择菜品");
  try {
    const result = await api("/api/orders", {
      method: "POST",
      body: JSON.stringify({ items: [...state.cart.entries()].map(([dishId, quantity]) => ({ dishId, quantity })) }),
    });
    state.cart.clear(); closeModal(); render();
    modal(`<div class="order-success"><span>✓</span><h2>下单成功</h2><p>请记下订单号，方便到店核对</p><strong>${escapeHtml(result.orderNo)}</strong><button class="primary-button wide-button" data-dismiss>完成</button></div>`, "small-sheet");
  } catch (error) { showToast(error.message); }
}

async function showOrders() {
  try {
    const orders = await api("/api/admin/orders");
    modal(`<div class="sheet-heading"><div><span class="sheet-kicker">ORDER DESK</span><h2>最近订单</h2></div><button class="close-button" data-dismiss>×</button></div>
      <div class="orders-list">${orders.length ? orders.map((order) => `<article class="order-card"><div class="order-card-head"><strong>${escapeHtml(order.orderNo)}</strong><span class="order-status ${order.status === "已完成" ? "done" : ""}">${escapeHtml(order.status)}</span></div><small>${new Date(order.createdAt).toLocaleString("zh-CN")}</small><p>${order.items.map((item) => `${escapeHtml(item.name)} × ${item.quantity}`).join("、")}</p>${order.status === "待制作" ? `<button class="outline-button complete-order" data-complete="${order.id}">标记完成</button>` : ""}</article>`).join("") : `<p class="muted center">还没有订单</p>`}</div>`, "orders-sheet");
    $("#modal-root").querySelectorAll("[data-complete]").forEach((button) => button.addEventListener("click", async () => {
      try { await api(`/api/admin/orders/${button.dataset.complete}/complete`, { method: "POST" }); await showOrders(); }
      catch (error) { showToast(error.message); }
    }));
  } catch (error) { showToast(error.message); }
}

function openCheckout() { openCart(); }
function installEvents() {
  $("#manage-toggle").addEventListener("click", requireAdmin);
  $("#add-category").addEventListener("click", openCategoryForm);
  $("#add-dish").addEventListener("click", openDishForm);
  $("#show-orders").addEventListener("click", showOrders);
  $("#empty-add").addEventListener("click", () => state.categories.length ? openDishForm() : openCategoryForm());
  $("#cart-open").addEventListener("click", openCart);
  $("#checkout-open").addEventListener("click", openCheckout);
}

function renderCartBar() {
  const count = cartCount();
  $("#cart-bar").classList.toggle("hidden", count === 0);
  $("#cart-badge").textContent = count;
  $("#cart-hint").textContent = `已选 ${count} 件 · 点击查看`;
}

installEvents();
loadMenu();
