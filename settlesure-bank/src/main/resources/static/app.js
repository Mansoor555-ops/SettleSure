const formatInr = (paise) => {
    const num = Number(paise || 0) / 100;
    return `₹${num.toLocaleString("en-IN", { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;
};

const statusTone = (v) => {
    if (["CONFIRMED_SUCCESS", "SETTLED", "ACCEPTED", "DISPATCHED", "APPROVED", "RESOLVED", "SUCCEEDED"].includes(v)) return "ok";
    if (["AMBIGUOUS", "DISCREPANCY", "DISPATCH_TIMEOUT", "CONFIRMED_FAILURE", "REJECTED", "OPEN", "FAILED"].includes(v)) return "danger";
    if (["UNKNOWN", "PENDING_AT_RAIL", "DISPATCH_PENDING", "PENDING_APPROVAL", "PENDING"].includes(v)) return "warn";
    return "";
};

const st = (v) => `<span class="st ${statusTone(v)}"><i class="dot ${statusTone(v)}"></i>${v}</span>`;

const SCENARIOS = [
    { id: "HAPPY_PATH", desc: "Rail processes payment and returns 200 OK SUCCEEDED." },
    { id: "PROCESSED_RESPONSE_LOST", desc: "Rail processes payment (SUCCEEDED), but drops the HTTP response (504). Bank holds funds until Poll recovers truth." },
    { id: "REQUEST_LOST", desc: "Request dropped before reaching rail. Status poll returns 404 NOT_FOUND." },
    { id: "RECEIVED_NOT_PROCESSED", desc: "Rail receives request and returns FAILED. Bank releases hold to customer." },
    { id: "DELAYED_STATUS_VISIBILITY", desc: "Rail processes payment, but hides status from GET /status for 2 seconds." },
    { id: "TEMPORARY_OUTAGE", desc: "Rail returns 503 Service Unavailable; Outbox keeps event queued for retry." }
];

const TITLES = {
    "payments": "Payment Instructions",
    "fault-lab": "Rail Simulation",
    "ledger": "General Ledger",
    "reconciliation": "Reconciliation",
    "approvals": "Exceptions & Approvals"
};

let allPayments = [];

function showToast(msg, isError = false) {
    const el = document.getElementById("toast");
    el.textContent = msg;
    el.className = isError ? "toast error" : "toast";
    setTimeout(() => el.classList.add("hidden"), 4000);
}

async function api(url, options = {}) {
    const { headers = {}, ...rest } = options;
    const res = await fetch(url, {
        ...rest,
        headers: { "Content-Type": "application/json", ...headers }
    });
    const text = await res.text();
    let data;
    try { data = JSON.parse(text); } catch { data = text; }
    if (!res.ok) throw new Error(data?.error || text || `HTTP ${res.status}`);
    return data;
}

document.querySelectorAll(".nav-link").forEach(btn => {
    btn.addEventListener("click", () => {
        document.querySelectorAll(".nav-link").forEach(b => b.classList.remove("active"));
        document.querySelectorAll(".view").forEach(v => v.classList.remove("active"));
        btn.classList.add("active");
        const view = btn.dataset.view;
        document.getElementById(`view-${view}`).classList.add("active");
        document.getElementById("view-title").textContent = TITLES[view] || view;
    });
});

window.closeModals = () => {
    document.getElementById("modal-backdrop").classList.add("hidden");
    document.getElementById("modal-pay").classList.add("hidden");
    document.getElementById("modal-fund").classList.add("hidden");
    document.getElementById("inspector-drawer").classList.add("hidden");
};

document.getElementById("btn-open-pay").addEventListener("click", () => {
    document.getElementById("modal-backdrop").classList.remove("hidden");
    document.getElementById("modal-pay").classList.remove("hidden");
});
document.getElementById("btn-open-fund").addEventListener("click", () => {
    document.getElementById("modal-backdrop").classList.remove("hidden");
    document.getElementById("modal-fund").classList.remove("hidden");
});
document.getElementById("btn-close-drawer").addEventListener("click", window.closeModals);
document.getElementById("modal-backdrop").addEventListener("click", window.closeModals);

async function refreshAll() {
    try {
        const [summary, payments, ledger, investigations, simrail] = await Promise.all([
            api("/api/v1/monitoring/summary"),
            api("/api/v1/ui/payments"),
            api("/api/v1/ui/ledger"),
            api("/api/v1/ui/investigations"),
            api("/api/v1/ui/simrail/scenario")
        ]);
        allPayments = payments;

        document.getElementById("kpi-unresolved").textContent = summary.unresolvedPayments;
        document.getElementById("kpi-investigations").textContent = summary.openInvestigations;
        document.getElementById("kpi-outbox").textContent = summary.pendingOutboxEvents;
        document.getElementById("outbox-badge").textContent = summary.pendingOutboxEvents;
        document.getElementById("kpi-trial").textContent = formatInr(summary.trialBalanceDiffInrPaise);

        const srEl = document.getElementById("simrail-status");
        srEl.innerHTML = `<i class="dot ${simrail.online ? "ok" : "danger"}"></i>8081`;
        document.getElementById("simrail-mode").textContent = simrail.scenario || "OFFLINE";

        renderScenarios(simrail.scenario);
        renderPayments(filterPayments());
        renderLedger(ledger);
        renderInvestigations(investigations);
    } catch (e) {
        showToast(e.message, true);
    }
}

function filterPayments() {
    const q = (document.getElementById("search-input").value || "").trim().toLowerCase();
    if (!q) return allPayments;
    return allPayments.filter(p =>
        p.client_reference.toLowerCase().includes(q) ||
        p.source_account_id.toLowerCase().includes(q) ||
        p.rail_correlation_key.toLowerCase().includes(q)
    );
}

function renderPayments(payments) {
    const tbody = document.getElementById("payments-tbody");
    if (!payments.length) {
        tbody.innerHTML = `<tr><td colspan="9" class="muted">No payment instructions recorded.</td></tr>`;
        return;
    }
    tbody.innerHTML = payments.map(p => `
        <tr class="clickable" onclick="openInspector('${p.payment_id}')">
            <td><strong>${p.client_reference}</strong><br><span class="mono muted">${p.rail_correlation_key.slice(0, 14)}...</span></td>
            <td>${p.source_account_id} &rarr; ${p.destination_ref}</td>
            <td class="num"><strong>${formatInr(p.amount_minor)}</strong></td>
            <td>${st(p.instruction_status)}</td>
            <td>${st(p.dispatch_status)}</td>
            <td>${st(p.rail_outcome_status)}</td>
            <td>${st(p.settlement_status)}</td>
            <td>${st(p.investigation_status)}</td>
            <td class="num" onclick="event.stopPropagation()">
                <button class="btn btn-secondary btn-sm" onclick="pollPayment('${p.payment_id}')">Poll</button>
                <button class="btn btn-text btn-sm" onclick="openCase('${p.payment_id}')">Flag</button>
            </td>
        </tr>
    `).join("");
}

function renderScenarios(activeScenario) {
    document.getElementById("scenario-grid").innerHTML = SCENARIOS.map(s => `
        <button class="scenario-card ${s.id === activeScenario ? "active" : ""}" onclick="setScenario('${s.id}')">
            <h3>${s.id}</h3>
            <p>${s.desc}</p>
        </button>
    `).join("");
}

window.setScenario = async (scenario) => {
    try {
        await api("/api/v1/ui/simrail/scenario", {
            method: "POST",
            body: JSON.stringify({ scenario })
        });
        showToast(`Rail mode set to ${scenario}`);
        refreshAll();
    } catch (e) { showToast(e.message, true); }
};

function renderLedger(ledger) {
    document.getElementById("balances-tbody").innerHTML = ledger.balances.map(b => `
        <tr>
            <td class="mono">${b.account_code}</td>
            <td>${b.account_name}</td>
            <td class="mono">${b.sub_account_id}</td>
            <td class="num"><strong>${formatInr(b.balance_minor)}</strong></td>
        </tr>
    `).join("");

    document.getElementById("journals-tbody").innerHTML = ledger.journals.map(j => `
        <tr>
            <td>${j.entry_type}</td>
            <td class="mono">${j.account_code}/${j.sub_account_id}</td>
            <td>${st(j.direction)}</td>
            <td class="num">${formatInr(j.amount_minor)}</td>
        </tr>
    `).join("");
}

function renderInvestigations(cases) {
    const tbody = document.getElementById("investigations-tbody");
    if (!cases.length) {
        tbody.innerHTML = `<tr><td colspan="6" class="muted">No exception cases recorded.</td></tr>`;
        return;
    }
    tbody.innerHTML = cases.map(c => `
        <tr>
            <td class="mono">${c.case_id.slice(0,8)}...<br><span class="muted">${c.payment_id.slice(0,8)}...</span></td>
            <td>${c.reason_code}</td>
            <td>${st(c.case_status)}</td>
            <td>${c.approval_status ? st(c.approval_status) : "—"}</td>
            <td class="mono">${c.maker_id || "—"} / ${c.checker_id || "—"}</td>
            <td class="num">
                ${!c.approval_id ? `<button class="btn btn-secondary btn-sm" onclick="proposeRefund('${c.case_id}')">Propose Refund</button>` : ""}
                ${c.approval_status === "PENDING" ? `
                    <button class="btn btn-primary btn-sm" onclick="decide('${c.approval_id}', 'checker_bob', true)">Approve</button>
                    <button class="btn btn-secondary btn-sm" onclick="decide('${c.approval_id}', 'checker_bob', false)">Reject</button>
                ` : ""}
            </td>
        </tr>
    `).join("");
}

window.openInspector = async (paymentId) => {
    try {
        const d = await api(`/api/v1/ui/payments/${paymentId}/details`);
        const p = d.payment;
        document.getElementById("drawer-title").textContent = `${p.clientReference} — ${formatInr(p.amountMinor)}`;
        document.getElementById("drawer-subtitle").textContent = `${p.railCorrelationKey}`;
        document.getElementById("drawer-body").innerHTML = `
            <div class="dim-grid">
                <div class="dim-box"><span>Instruction</span>${st(p.instructionStatus)}</div>
                <div class="dim-box"><span>Dispatch</span>${st(p.dispatchStatus)}</div>
                <div class="dim-box"><span>Rail Outcome</span>${st(p.railOutcomeStatus)}</div>
                <div class="dim-box"><span>Settlement</span>${st(p.settlementStatus)}</div>
                <div class="dim-box"><span>Return</span>${st(p.returnStatus)}</div>
                <div class="dim-box"><span>Exception</span>${st(p.investigationStatus)}</div>
            </div>
            <div style="display:flex;gap:8px;flex-wrap:wrap;">
                ${p.instructionStatus === "ACCEPTED" && p.dispatchStatus === "NOT_DISPATCHED" ? `<button class="btn btn-secondary btn-sm" onclick="cancelPayment('${p.paymentId}')">Cancel Instruction</button>` : ""}
                ${p.settlementStatus === "SETTLED" && p.returnStatus === "NONE" ? `<button class="btn btn-secondary btn-sm" onclick="triggerReturn('${p.paymentId}', 'return')">Record Return</button>` : ""}
                ${p.returnStatus === "RETURN_RECEIVED" ? `<button class="btn btn-primary btn-sm" onclick="triggerReturn('${p.paymentId}', 'return-settle')">Settle Return (Nostro)</button>` : ""}
            </div>
            <div>
                <h3>Dispatch Attempts (${d.attempts.length})</h3>
                ${d.attempts.map(a => `<div class="dim-box mono">#${a.attempt_number}: ${a.status} (${a.outcome_classification || "—"})</div>`).join("") || '<span class="muted">Not dispatched</span>'}
            </div>
            <div>
                <h3>Evidence (${d.evidence.length})</h3>
                ${d.evidence.map(e => `<div class="dim-box mono">${e.source} &rarr; ${e.claimed_outcome} (${e.external_ref})</div>`).join("") || '<span class="muted">None recorded</span>'}
            </div>
            <div>
                <h3>Journal Lines</h3>
                <table>
                    <thead><tr><th>Type</th><th>Account</th><th>Dir</th><th class="num">Amount</th></tr></thead>
                    <tbody>
                        ${d.journals.map(j => `<tr><td>${j.entry_type}</td><td class="mono">${j.account_code}/${j.sub_account_id}</td><td>${st(j.direction)}</td><td class="num">${formatInr(j.amount_minor)}</td></tr>`).join("")}
                    </tbody>
                </table>
            </div>
        `;
        document.getElementById("modal-backdrop").classList.remove("hidden");
        document.getElementById("inspector-drawer").classList.remove("hidden");
    } catch (e) { showToast(e.message, true); }
};

window.pollPayment = async (id) => {
    try {
        await api(`/api/v1/ui/payments/${id}/poll`, { method: "POST" });
        showToast("Status poll completed");
        refreshAll();
    } catch (e) { showToast(e.message, true); }
};

window.cancelPayment = async (id) => {
    try {
        await api(`/api/v1/payments/${id}/cancel`, { method: "POST" });
        showToast("Payment cancelled and hold released");
        window.closeModals();
        refreshAll();
    } catch (e) { showToast(e.message, true); }
};

window.triggerReturn = async (id, action) => {
    try {
        await api(`/api/v1/ui/payments/${id}/${action}`, { method: "POST" });
        showToast(action === "return" ? "Return recorded (DR 1020 / CR 2010)" : "Return settled (DR 1010 / CR 1020)");
        window.openInspector(id);
        refreshAll();
    } catch (e) { showToast(e.message, true); }
};

window.openCase = async (paymentId) => {
    try {
        await api("/api/v1/ui/investigations/open", {
            method: "POST",
            body: JSON.stringify({ paymentId, reasonCode: "MANUAL_REVIEW" })
        });
        showToast("Exception case opened");
        refreshAll();
    } catch (e) { showToast(e.message, true); }
};

window.proposeRefund = async (caseId) => {
    try {
        await api("/api/v1/ui/approvals/propose", {
            method: "POST",
            body: JSON.stringify({ caseId, actionType: "FORCE_REFUND", makerId: "maker_alice", justification: "Operator refund proposal" })
        });
        showToast("Proposal submitted");
        refreshAll();
    } catch (e) { showToast(e.message, true); }
};

window.decide = async (approvalId, checkerId, approved) => {
    try {
        await api(`/api/v1/ui/approvals/${approvalId}/decide`, {
            method: "POST",
            body: JSON.stringify({ checkerId, approved })
        });
        showToast(approved ? "Approved" : "Rejected");
        refreshAll();
    } catch (e) { showToast(e.message, true); }
};

document.getElementById("form-seed").addEventListener("submit", async (e) => {
    e.preventDefault();
    try {
        const accountId = document.getElementById("seed-account").value;
        const amountMinor = Number(document.getElementById("seed-amount").value);
        await api("/api/v1/ui/seed", { method: "POST", body: JSON.stringify({ accountId, amountMinor }) });
        window.closeModals();
        showToast(`Credited ${accountId} (${formatInr(amountMinor)})`);
        refreshAll();
    } catch (err) { showToast(err.message, true); }
});

document.getElementById("form-pay").addEventListener("submit", async (e) => {
    e.preventDefault();
    try {
        const idemKey = "ui-" + crypto.randomUUID();
        const clientReference = "REF-" + Math.floor(100000 + Math.random() * 900000);
        await api("/api/v1/payments", {
            method: "POST",
            headers: { "Idempotency-Key": idemKey },
            body: JSON.stringify({
                clientReference,
                sourceAccountId: document.getElementById("pay-source").value,
                destinationRef: document.getElementById("pay-dest").value,
                amountMinor: Number(document.getElementById("pay-amount").value),
                currency: "INR"
            })
        });
        window.closeModals();
        showToast(`Submitted ${clientReference}`);
        refreshAll();
    } catch (err) { showToast(err.message, true); }
});

document.getElementById("btn-process-outbox").addEventListener("click", async () => {
    try {
        const res = await api("/api/v1/ui/outbox/process", { method: "POST" });
        showToast(`Dispatched ${res.processed} event(s)`);
        refreshAll();
    } catch (err) { showToast(err.message, true); }
});

document.getElementById("btn-fill-sample-csv").addEventListener("click", () => {
    const p = allPayments.find(x => x.rail_outcome_status === "CONFIRMED_SUCCESS") || allPayments[0];
    if (!p) { showToast("No payments available", true); return; }
    document.getElementById("rail-csv").value =
        `rail_correlation_key,amount_minor,currency,rail_status\n${p.rail_correlation_key},${p.amount_minor},${p.currency},SUCCEEDED`;
    document.getElementById("nostro-csv").value =
        `statement_ref,rail_correlation_key,amount_minor,currency,direction,batch_ref\nSTMT-${p.payment_id.slice(0,8)},${p.rail_correlation_key},${p.amount_minor},${p.currency},CREDIT,BATCH-01`;
});

document.getElementById("btn-reconcile").addEventListener("click", async () => {
    try {
        const res = await api("/api/v1/ui/reconcile", {
            method: "POST",
            body: JSON.stringify({
                railCsv: document.getElementById("rail-csv").value,
                nostroCsv: document.getElementById("nostro-csv").value
            })
        });
        document.getElementById("recon-result").textContent = JSON.stringify(res, null, 2);
        showToast(`Matched: ${res.matchedCount}, Breaks: ${res.breakCount}`);
        refreshAll();
    } catch (err) { showToast(err.message, true); }
});

document.getElementById("search-input").addEventListener("input", () => renderPayments(filterPayments()));
document.getElementById("btn-refresh").addEventListener("click", refreshAll);

async function ensureOpsSession(username) {
    const me = await fetch("/api/v1/auth/me").then(r => r.json());
    if (!me.authenticated || (username && me.username !== username)) {
        const body = new URLSearchParams({ username: username || "op_vikram", password: "password" });
        await fetch("/api/v1/auth/login", { method: "POST", body });
    }
    const updated = await fetch("/api/v1/auth/me").then(r => r.json());
    const sel = document.getElementById("ops-user-switch");
    if (sel && updated.username) sel.value = updated.username;
}

document.getElementById("ops-user-switch").addEventListener("change", async (e) => {
    await ensureOpsSession(e.target.value);
    showToast(`Signed in as ${e.target.value}`);
    refreshAll();
});

ensureOpsSession().then(refreshAll);
