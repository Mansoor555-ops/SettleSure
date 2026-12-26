const formatInr = (paise) => `₹${(Number(paise || 0) / 100).toLocaleString("en-IN", { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;

function showToast(msg, isError = false) {
    const el = document.getElementById("toast");
    el.textContent = msg;
    el.className = isError ? "toast error" : "toast";
    setTimeout(() => el.classList.add("hidden"), 3500);
}

async function loadPortal() {
    const me = await fetch("/api/v1/auth/me").then(r => r.json());
    if (!me.authenticated) {
        document.getElementById("login-panel").classList.remove("hidden");
        document.getElementById("portal-content").classList.add("hidden");
        return;
    }
    document.getElementById("login-panel").classList.add("hidden");
    document.getElementById("portal-content").classList.remove("hidden");

    const data = await fetch("/api/v1/customer/overview").then(r => r.json());
    document.getElementById("cust-user").textContent = data.username;
    document.getElementById("cust-acct").textContent = data.accountId;
    document.getElementById("cust-acct-kpi").textContent = data.accountId;
    document.getElementById("cust-balance").textContent = formatInr(data.balanceMinor);
    document.getElementById("cust-benef-count").textContent = data.beneficiaries.length;
    document.getElementById("cust-tx-count").textContent = data.transactions.length;

    document.getElementById("cust-tx-tbody").innerHTML = data.transactions.map(t => {
        const statusLabel = t.rail_outcome_status === "CONFIRMED_SUCCESS" ? "Completed"
            : t.rail_outcome_status === "CONFIRMED_FAILURE" ? "Failed / Refunded"
            : "Processing";
        const tone = t.rail_outcome_status === "CONFIRMED_SUCCESS" ? "ok"
            : t.rail_outcome_status === "CONFIRMED_FAILURE" ? "danger" : "warn";
        return `
            <tr>
                <td class="mono">${t.client_reference}</td>
                <td>${t.destination_ref}</td>
                <td class="num"><strong>${formatInr(t.amount_minor)}</strong></td>
                <td><span class="st ${tone}"><i class="dot ${tone}"></i>${statusLabel}</span></td>
            </tr>
        `;
    }).join("") || `<tr><td colspan="4" class="muted">No transfers yet.</td></tr>`;
}

document.getElementById("form-login").addEventListener("submit", async (e) => {
    e.preventDefault();
    const body = new URLSearchParams({
        username: document.getElementById("login-user").value,
        password: document.getElementById("login-pass").value
    });
    const res = await fetch("/api/v1/auth/login", { method: "POST", body });
    if (!res.ok) { showToast("Invalid credentials", true); return; }
    loadPortal();
});

document.getElementById("btn-logout").addEventListener("click", async () => {
    await fetch("/api/v1/auth/logout", { method: "POST" });
    loadPortal();
});

document.getElementById("form-transfer").addEventListener("submit", async (e) => {
    e.preventDefault();
    const res = await fetch("/api/v1/customer/transfer", {
        method: "POST",
        headers: {
            "Content-Type": "application/json",
            "Idempotency-Key": "cust-" + crypto.randomUUID()
        },
        body: JSON.stringify({
            clientReference: "TX-" + Math.floor(100000 + Math.random() * 900000),
            destinationRef: document.getElementById("tx-dest").value,
            amountMinor: Number(document.getElementById("tx-amount").value)
        })
    });
    if (!res.ok) {
        const err = await res.json().catch(() => ({}));
        showToast(err.error || "Transfer failed", true);
        return;
    }
    showToast("Transfer submitted");
    loadPortal();
});

document.getElementById("form-benef").addEventListener("submit", async (e) => {
    e.preventDefault();
    await fetch("/api/v1/customer/beneficiaries", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
            beneficiaryRef: document.getElementById("b-ref").value,
            displayName: document.getElementById("b-name").value,
            bankName: document.getElementById("b-bank").value
        })
    });
    showToast("Beneficiary saved");
    loadPortal();
});

loadPortal();
