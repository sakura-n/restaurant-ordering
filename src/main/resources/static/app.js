const $ = (selector) => document.querySelector(selector);
const escapeHtml = (value = "") => String(value).replace(/[&<>"']/g, (char) => ({
  "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;",
}[char]));
let toastTimer;
let dailyRevision = 0;
const state = {
  categories: [], dishes: [], activeCategory: "", searchQuery: "",
  cart: new Map(), dailySelection: [], todayOrders: [], dailyLoading: false, dailyMutationInFlight: false,
  dailyLoadFailed: false, dailyBoardSignature: "",
  adminKey: "", manage: false,
};
const FALLBACK_IMAGE = "https://images.unsplash.com/photo-1546069901-ba9599a7e63c?auto=format&fit=crop&w=900&q=85";

function showToast(message) {
  const node = $("#toast");
  node.textContent = message;
  node.classList.add("visible");
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => node.classList.remove("visible"), 2600);
}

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

function applyDailyBoard(board) {
  const signature = JSON.stringify([board.date, board.selection || [], board.orders || []]);
  if (signature === state.dailyBoardSignature) return false;
  state.dailyBoardSignature = signature;
  state.dailySelection = board.selection || [];
  state.cart = new Map(state.dailySelection.map((item) => [item.dishId, item.quantity]));
  state.todayOrders = board.orders || [];
  return true;
}

async function loadDailyBoard() {
  if (state.dailyLoading || state.dailyMutationInFlight) return;
  state.dailyLoading = true;
  const revision = dailyRevision;
  try {
    const board = await api("/api/orders/today");
    if (revision !== dailyRevision) return;
    if (!applyDailyBoard(board)) return;
    const cartWasOpen = Boolean($("#modal-root").querySelector(".cart-sheet"));
    const editingOrderNo = $("#modal-root .order-edit-sheet")?.dataset.orderNo;
    const scrollTop = $("#modal-root .cart-items")?.scrollTop || 0;
    render();
    if (cartWasOpen) {
      openCart();
      const items = $("#modal-root .cart-items");
      if (items) items.scrollTop = scrollTop;
    } else if (editingOrderNo) openOrderDetail(editingOrderNo);
    state.dailyLoadFailed = false;
  } catch (error) {
    console.error("无法同步今日共享点单", error);
    if (!state.dailyLoadFailed) showToast("今日共享清单同步失败，请检查网络后重试");
    state.dailyLoadFailed = true;
  } finally {
    state.dailyLoading = false;
  }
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
    button.addEventListener("click", () => {
      state.activeCategory = button.dataset.category;
      state.searchQuery = "";
      $("#dish-search").value = "";
      render();
    });
  });
  const query = state.searchQuery.trim().toLocaleLowerCase();
  const visible = state.dishes.filter((dish) => {
    if (!query) return dish.category === state.activeCategory;
    const searchable = [dish.name, dish.description, dish.category, dish.difficulty, ...(dish.ingredients || [])]
      .filter(Boolean).join(" ").toLocaleLowerCase();
    return searchable.includes(query);
  });
  $("#section-title").textContent = query ? "搜索结果" : state.activeCategory || "菜单";
  $("#filtered-count").textContent = `${visible.length} 道`;
  $("#dish-count").textContent = `${state.dishes.length} 道家常美味`;
  $("#empty-state").classList.toggle("hidden", visible.length > 0);
  $("#empty-state p").textContent = query ? "没有找到相关菜品" : state.categories.length ? "这个分类还没有菜品" : "先添加一个菜单分类";
  $("#empty-add").textContent = state.categories.length ? "添加第一道菜" : "添加大类";
  $("#empty-add").classList.toggle("hidden", Boolean(query));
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
          <div class="quantity-control">${qty ? `<button class="quantity-button minus" data-qty="${dish.id}" data-change="-1" ${state.dailyMutationInFlight ? "disabled" : ""}>−</button><span class="quantity-number">${qty}</span>` : ""}
            <button class="quantity-button plus" data-qty="${dish.id}" data-change="1" aria-label="添加${escapeHtml(dish.name)}" ${state.dailyMutationInFlight ? "disabled" : ""}>＋</button></div>
        </div>
      </div>
      ${state.manage && state.adminKey ? `<button class="delete-dish" data-delete-dish="${dish.id}">删除菜品</button>` : ""}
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
  $("#show-orders").classList.toggle("hidden", !state.manage);
  renderCartBar();
}

async function changeQuantity(id, amount) {
  if (state.dailyMutationInFlight) return;
  const detailWasOpen = Boolean($("#modal-root").querySelector(".detail-sheet"));
  const cartWasOpen = Boolean($("#modal-root").querySelector(".cart-sheet"));
  state.dailyMutationInFlight = true;
  dailyRevision += 1;
  try {
    const board = await api(`/api/orders/today/items/${id}`, {
      method: "PUT",
      body: JSON.stringify({ delta: amount }),
    });
    applyDailyBoard(board);
    state.dailyLoadFailed = false;
  } catch (error) {
    showToast(error.message);
  } finally {
    state.dailyMutationInFlight = false;
    render();
    if (detailWasOpen) openDishDetail(id);
    if (cartWasOpen) openCart();
  }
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
  $("#detail-add").addEventListener("click", () => { closeModal(); changeQuantity(id, 1); });
}

function toggleManageMenu() {
  if (state.manage) {
    state.adminKey = "";
    state.manage = false;
    render();
    return;
  }
  modal(`<div class="sheet-heading"><div><span class="sheet-kicker">MENU MANAGEMENT</span><h2>管理菜单</h2></div><button class="close-button" data-dismiss>×</button></div>
    <p class="muted">请输入管理口令以打开菜单管理。</p>
    <label class="field-label" for="admin-password">管理密码</label><input id="admin-password" class="text-input" type="password" autocomplete="current-password" placeholder="输入管理密码">
    <button id="admin-login" class="primary-button wide-button">验证并管理菜单</button>`, "small-sheet");
  $("#admin-password").focus();
  $("#admin-login").addEventListener("click", async () => {
    const password = $("#admin-password").value;
    if (!password) return showToast("请输入管理密码");
    try {
      await api("/api/admin/session", { method: "POST", body: JSON.stringify({ password }) });
      state.adminKey = password;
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
    ${state.adminKey ? `<div class="category-management">${state.categories.map((category) => `<div>${escapeHtml(category.name)}<button data-remove-category="${category.id}">删除</button></div>`).join("")}</div>` : ""}`, "small-sheet");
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
      <label class="field-label" for="dish-image">菜品图片</label><div class="image-row"><input id="dish-image" class="text-input" placeholder="填写图片链接">${state.adminKey ? `<label class="upload-button">选择图片<input id="dish-file" type="file" accept="image/jpeg,image/png,image/webp"></label>` : ""}</div>
      ${state.adminKey ? `<div class="ai-field"><div><label class="field-label">做法与食材</label><small>输入菜名后，可由 AI 推荐食材和做法</small></div><button id="ai-recipe" class="ai-button">✦ AI 生成</button></div>` : `<p class="muted">可手动填写食材和做法；图片上传及 AI 生成需管理员登录。</p>`}
      <label class="field-label" for="dish-ingredients">所需材料 <small>（每行一种，含用量）</small></label><textarea id="dish-ingredients" class="text-area" rows="5" placeholder="五花肉 200g&#10;青椒 1 个&#10;蒜 2 瓣"></textarea>
      <label class="field-label" for="dish-steps">烹饪做法 <small>（每行一步）</small></label><textarea id="dish-steps" class="text-area" rows="6" placeholder="食材洗净切好&#10;热锅下油，炒香配料&#10;加入主料翻炒至熟"></textarea>
      <label class="field-label" for="dish-description">菜品介绍</label><input id="dish-description" class="text-input" maxlength="200" placeholder="一句话介绍这道菜">
      <button id="save-dish" class="primary-button wide-button">保存菜品</button>
    </div>`, "form-sheet");
  if (state.adminKey) $("#dish-file").addEventListener("change", async (event) => {
    const file = event.target.files[0];
    if (!file) return;
    const formData = new FormData(); formData.append("file", file);
    try {
      const path = await api("/api/uploads", { method: "POST", body: formData });
      $("#dish-image").value = path;
    } catch (error) { showToast(error.message); }
  });
  if (state.adminKey) $("#ai-recipe").addEventListener("click", async () => {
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
    await Promise.all([loadMenu(), loadDailyBoard()]);
  } catch (error) { showToast(error.message); }
}

function openCart() {
  const lines = state.dishes.filter((dish) => state.cart.has(dish.id));
  const pending = lines.length ? `<h3 class="orders-section-title">待下单菜品</h3><div class="cart-items">${lines.map((dish) =>
    `<div class="cart-item"><img src="${escapeHtml(dish.imageUrl || FALLBACK_IMAGE)}" alt=""><div class="cart-item-copy"><strong>${escapeHtml(dish.name)}</strong><small>${escapeHtml(dish.category)}</small></div><div class="quantity-control"><button class="quantity-button minus" data-cart-change="${dish.id}" data-change="-1" ${state.dailyMutationInFlight ? "disabled" : ""}>−</button><b>${state.cart.get(dish.id)}</b><button class="quantity-button plus" data-cart-change="${dish.id}" data-change="1" ${state.dailyMutationInFlight ? "disabled" : ""}>＋</button></div></div>`,
  ).join("")}</div>` : `<p class="muted center">今天还没有待下单菜品</p>`;
  const completed = state.todayOrders.length ? `<h3 class="orders-section-title">今日已提交</h3><div class="orders-list">${state.todayOrders.map((order) =>
    `<article class="order-card"><div class="order-card-head"><strong>订单号 ${escapeHtml(order.orderNo)}</strong><small>${new Date(order.createdAt).toLocaleTimeString("zh-CN", { hour: "2-digit", minute: "2-digit" })}</small></div><p>${order.items.map((item) => `${escapeHtml(item.name)} × ${item.quantity}`).join("、")}</p><button class="outline-button" data-order-detail="${escapeHtml(order.orderNo)}">查看详情 / 修改</button></article>`,
  ).join("")}</div>` : "";
  modal(`<div class="sheet-heading"><div><span class="sheet-kicker">TODAY'S SHARED ORDERS</span><h2>我的订单</h2></div><button class="close-button" data-dismiss>×</button></div>
    <p class="daily-reset-note">全站设备实时同步，上海时间每日 00:00 刷新</p>
    ${pending}${completed}
    ${lines.length ? `<div class="cart-footer"><span>待下单 <strong>${cartCount()} 件</strong></span><button id="submit-order" class="primary-button">确认下单</button></div>` : ""}`, "cart-sheet orders-sheet");
  $("#modal-root").querySelectorAll("[data-cart-change]").forEach((button) => button.addEventListener("click", () => {
    changeQuantity(Number(button.dataset.cartChange), Number(button.dataset.change));
  }));
  $("#modal-root").querySelectorAll("[data-order-detail]").forEach((button) => {
    button.addEventListener("click", () => openOrderDetail(button.dataset.orderDetail));
  });
  $("#submit-order")?.addEventListener("click", submitOrder);
}

function openOrderDetail(orderNo) {
  const order = state.todayOrders.find((item) => item.orderNo === orderNo);
  if (!order) {
    closeModal();
    return showToast("订单已刷新或已过可修改日期");
  }
  const draft = new Map();
  let canEdit = true;
  for (const item of order.items) {
    const matches = item.dishId
      ? state.dishes.filter((dish) => dish.id === item.dishId)
      : state.dishes.filter((dish) => dish.name === item.name);
    if (matches.length !== 1) {
      canEdit = false;
      continue;
    }
    const id = matches[0].id;
    draft.set(id, (draft.get(id) || 0) + item.quantity);
  }

  function renderEditor() {
    const selected = [...draft.entries()].map(([id, quantity]) => {
      const dish = state.dishes.find((item) => item.id === id);
      if (!dish) return "";
      return `<div class="cart-item"><img src="${escapeHtml(dish.imageUrl || FALLBACK_IMAGE)}" alt=""><div class="cart-item-copy"><strong>${escapeHtml(dish.name)}</strong><small>${escapeHtml(dish.category)}</small></div><div class="quantity-control"><button class="quantity-button minus" data-edit-change="${id}" data-change="-1" ${state.dailyMutationInFlight ? "disabled" : ""}>−</button><b>${quantity}</b><button class="quantity-button plus" data-edit-change="${id}" data-change="1" ${state.dailyMutationInFlight ? "disabled" : ""}>＋</button></div></div>`;
    }).join("");
    const available = state.dishes.filter((dish) => !draft.has(dish.id));
    modal(`<div class="sheet-heading"><div><span class="sheet-kicker">ORDER ${escapeHtml(order.orderNo)}</span><h2>订单详情</h2></div><button class="close-button" data-dismiss>×</button></div>
      <p class="daily-reset-note">今日订单可修改，上海时间 00:00 后自动归档</p>
      <div class="order-editor-items">${canEdit ? selected : order.items.map((item) => `<div class="order-detail-line">${escapeHtml(item.name)} <b>× ${item.quantity}</b></div>`).join("")}</div>
      ${canEdit ? `<div class="order-edit-add"><select id="edit-order-dish" class="text-input"><option value="">选择要添加的菜品</option>${available.map((dish) => `<option value="${dish.id}">${escapeHtml(dish.name)}</option>`).join("")}</select><button id="add-order-dish" class="outline-button" ${available.length ? "" : "disabled"}>添加</button></div>
        <button id="save-order-changes" class="primary-button wide-button" ${state.dailyMutationInFlight || draft.size === 0 ? "disabled" : ""}>保存修改</button>`
        : `<p class="muted">订单中包含已下架或无法识别的菜品，暂时只能查看。</p>`}
      <button id="back-to-orders" class="outline-button wide-button">返回我的订单</button>`, "order-edit-sheet");
    $("#modal-root .order-edit-sheet").dataset.orderNo = orderNo;
    $("#modal-root").querySelectorAll("[data-edit-change]").forEach((button) => button.addEventListener("click", () => {
      const id = Number(button.dataset.editChange);
      const next = (draft.get(id) || 0) + Number(button.dataset.change);
      if (next <= 0) draft.delete(id); else draft.set(id, next);
      renderEditor();
    }));
    $("#add-order-dish")?.addEventListener("click", () => {
      const id = Number($("#edit-order-dish").value);
      if (!id) return showToast("请先选择菜品");
      draft.set(id, 1);
      renderEditor();
    });
    $("#save-order-changes")?.addEventListener("click", () => saveOrderChanges(orderNo, draft));
    $("#back-to-orders").addEventListener("click", openCart);
  }

  renderEditor();
}

async function saveOrderChanges(orderNo, draft) {
  if (!draft.size) return showToast("订单至少需要保留一道菜");
  if (state.dailyMutationInFlight) return;
  state.dailyMutationInFlight = true;
  dailyRevision += 1;
  let updated = false;
  try {
    const board = await api(`/api/orders/today/${encodeURIComponent(orderNo)}`, {
      method: "PUT",
      body: JSON.stringify({ items: [...draft.entries()].map(([dishId, quantity]) => ({ dishId, quantity })) }),
    });
    applyDailyBoard(board);
    state.dailyLoadFailed = false;
    updated = true;
  } catch (error) {
    showToast(error.message);
  } finally {
    state.dailyMutationInFlight = false;
    render();
  }
  if (updated) {
    showToast("订单已更新");
    openOrderDetail(orderNo);
  } else {
    await loadDailyBoard();
  }
}

function cartCount() {
  return [...state.cart.values()].reduce((sum, quantity) => sum + quantity, 0);
}

async function submitOrder() {
  if (!state.cart.size) return showToast("请先选择菜品");
  if (state.dailyMutationInFlight) return;
  state.dailyMutationInFlight = true;
  dailyRevision += 1;
  try {
    const result = await api("/api/orders/today", {
      method: "POST",
    });
    applyDailyBoard(result.board);
    closeModal();
    render();
    modal(`<div class="order-success"><span>✓</span><h2>下单成功</h2><p>请记下订单号，方便到店核对</p><strong>${escapeHtml(result.orderNo)}</strong><button class="primary-button wide-button" data-dismiss>完成</button></div>`, "small-sheet");
  } catch (error) {
    showToast(error.message);
  } finally {
    state.dailyMutationInFlight = false;
    render();
  }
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
  $("#dish-search").addEventListener("input", (event) => {
    state.searchQuery = event.target.value;
    render();
  });
  $("#manage-toggle").addEventListener("click", toggleManageMenu);
  $("#add-category").addEventListener("click", openCategoryForm);
  $("#add-dish").addEventListener("click", openDishForm);
  $("#show-orders").addEventListener("click", showOrders);
  $("#empty-add").addEventListener("click", () => {
    if (!state.manage) return toggleManageMenu();
    state.categories.length ? openDishForm() : openCategoryForm();
  });
  $("#cart-open").addEventListener("click", openCart);
  $("#checkout-open").addEventListener("click", openCheckout);
}

function renderCartBar() {
  const count = cartCount();
  $("#cart-bar").classList.toggle("hidden", count === 0 && state.todayOrders.length === 0);
  $("#cart-badge").textContent = count;
  $("#checkout-open").classList.toggle("hidden", count === 0);
  $("#cart-hint").textContent = count
    ? `待下单 ${count} 件 · 今日已下单 ${state.todayOrders.length} 笔`
    : `今日已下单 ${state.todayOrders.length} 笔 · 次日自动刷新`;
}

installEvents();
document.addEventListener("visibilitychange", () => {
  if (!document.hidden) loadDailyBoard();
});
window.setInterval(() => {
  if (!document.hidden) loadDailyBoard();
}, 5_000);
loadMenu();
loadDailyBoard();
