const state = {
    data: null,
    lastJson: "",
    statusFilter: "ALL",
    logCategory: "ALL",
    search: "",
    selectedPriority: "NORMAL",
    admitPatient: null,
    selectedWard: "ICU"
};

let toastTimer = null;

function esc(value) {
    return String(value ?? "")
        .replace(/&/g, "&amp;")
        .replace(/</g, "&lt;")
        .replace(/>/g, "&gt;")
        .replace(/"/g, "&quot;");
}

function showToast(message, isError = false) {
    const toast = document.getElementById("toast");
    const msgEl = document.getElementById("toastMessage");
    msgEl.textContent = message;
    toast.classList.toggle("error", isError);
    toast.classList.remove("hidden");
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => toast.classList.add("hidden"), 3600);
}

function priorityBadge(priority) {
    const cls = priority === "CRITICAL"
        ? "badge-critical"
        : priority === "URGENT"
            ? "badge-urgent"
            : "badge-normal";
    return `<span class="badge ${cls}">${esc(priority)}</span>`;
}

function statusBadge(status) {
    const map = {
        WAITING: ["badge-waiting", "Waiting"],
        IN_CONSULTATION: ["badge-consulting", "Consulting"],
        TREATED: ["badge-treated", "Treated"],
        ADMITTED: ["badge-admitted", "Admitted"]
    };
    const [cls, label] = map[status] || ["badge-waiting", status];
    return `<span class="badge ${cls}">${esc(label)}</span>`;
}

async function fetchState() {
    try {
        const res = await fetch("/api/state", { cache: "no-store" });
        if (!res.ok) {
            return;
        }
        const raw = await res.text();
        if (raw === state.lastJson) {
            return;
        }
        state.lastJson = raw;
        state.data = JSON.parse(raw);
        renderAll();
    } catch (_) {
    }
}

function renderAll() {
    const d = state.data;
    if (!d) {
        return;
    }

    const liveBadge = document.getElementById("liveBadge");
    const liveBadgeText = document.getElementById("liveBadgeText");
    const btnDemo = document.getElementById("btnDemo");
    const btnReset = document.getElementById("btnReset");

    liveBadge.classList.toggle("simulating", d.demoRunning);
    liveBadgeText.textContent = d.demoRunning
        ? "Concurrency Demo Running..."
        : `${d.doctors.length} Doctor Threads Active`;
    btnDemo.disabled = d.demoRunning;
    btnReset.disabled = d.demoRunning;

    const icu = d.wards.find(w => w.name === "ICU") || { availableBeds: 0, totalBeds: 0 };
    const gen = d.wards.find(w => w.name === "GENERAL") || { availableBeds: 0, totalBeds: 0 };

    document.getElementById("kpiQueue").textContent = d.queueSize;
    document.getElementById("kpiConsulting").textContent = d.stats.consulting;
    document.getElementById("kpiTreated").textContent = d.stats.treated + d.stats.admitted;
    document.getElementById("kpiIcu").textContent = `${icu.availableBeds} / ${icu.totalBeds}`;
    document.getElementById("kpiGeneralMeta").textContent = `General: ${gen.availableBeds} / ${gen.totalBeds} free`;
    document.getElementById("monitorPill").textContent = d.monitorSummary;

    renderDoctors(d.doctors);
    renderWards(d.wards);
    renderPatients(d.patients);
    renderQueue(d.queuedTickets);
    renderActivities(d.activities);
    renderAdmissions(d.admissions);
}

function renderDoctors(doctors) {
    const grid = document.getElementById("doctorGrid");
    grid.innerHTML = doctors.map(doc => `
        <article class="card doctor-card ${doc.busy ? "busy" : ""}">
            <div class="doctor-top">
                <span class="thread-tag">${esc(doc.threadName)}</span>
                <span class="handled-tag">${doc.patientsHandled} treated</span>
            </div>
            <div>
                <div class="doctor-name">${esc(doc.doctorName)}</div>
                <div class="doctor-specialty">${esc(doc.specialty)}</div>
            </div>
            <div class="doctor-state">
                <div class="doctor-state-left">
                    <span class="${doc.busy ? "dot-busy" : "dot-idle"}"></span>
                    <span class="doctor-state-text">
                        ${doc.busy ? `Treating ${esc(doc.currentPatient)}` : "Available · Waiting on queue"}
                    </span>
                </div>
                ${doc.busy && doc.currentPriority ? priorityBadge(doc.currentPriority) : ""}
            </div>
        </article>
    `).join("");
}

function renderWards(wards) {
    const grid = document.getElementById("wardGrid");
    grid.innerHTML = wards.map(w => {
        const occupied = w.totalBeds - w.availableBeds;
        const pct = w.totalBeds > 0 ? Math.round((occupied / w.totalBeds) * 100) : 0;
        const fillCls = w.availableBeds === 0 ? "full" : pct >= 50 ? "warn" : "";
        const badge = w.availableBeds === 0
            ? `<span class="badge badge-full">Full · Rollback Enforced</span>`
            : `<span class="badge badge-ok">Accepting Admissions</span>`;

        return `
            <div class="ward-card">
                <div class="ward-head">
                    <span class="ward-name">${esc(w.name)} Ward</span>
                    ${badge}
                </div>
                <div class="ward-beds">
                    ${w.availableBeds} <span>/ ${w.totalBeds} beds available</span>
                </div>
                <div class="progress-track">
                    <div class="progress-fill ${fillCls}" style="width: ${pct}%"></div>
                </div>
            </div>
        `;
    }).join("");
}

function renderPatients(patients) {
    const body = document.getElementById("patientsBody");
    const q = state.search.trim().toLowerCase();
    const filtered = patients.filter(p => {
        if (state.statusFilter !== "ALL" && p.status !== state.statusFilter) {
            return false;
        }
        if (!q) {
            return true;
        }
        return p.name.toLowerCase().includes(q)
            || p.symptoms.toLowerCase().includes(q)
            || (p.assignedDoctor && p.assignedDoctor.toLowerCase().includes(q));
    });

    if (filtered.length === 0) {
        body.innerHTML = `<tr><td colspan="6" class="empty-state">No matching patient records in database.</td></tr>`;
        return;
    }

    body.innerHTML = filtered.map(p => {
        const isAdmitted = p.status === "ADMITTED";
        const actionHtml = isAdmitted
            ? `<span class="badge badge-admitted">Admitted</span>`
            : `<button class="btn btn-tinted btn-sm" data-admit-id="${p.id}" type="button">Admit</button>`;

        return `
            <tr>
                <td class="id-cell">#${p.id}</td>
                <td>
                    <div class="patient-main">${esc(p.name)}</div>
                    <div class="patient-sub">${esc(p.symptoms)}</div>
                </td>
                <td>${priorityBadge(p.priority)}</td>
                <td>${statusBadge(p.status)}</td>
                <td>${p.assignedDoctor ? esc(p.assignedDoctor) : "<span class='patient-sub'>Unassigned</span>"}</td>
                <td class="col-right">${actionHtml}</td>
            </tr>
        `;
    }).join("");
}

function renderQueue(tickets) {
    const list = document.getElementById("queueList");
    document.getElementById("queueCountPill").textContent = tickets.length;
    if (tickets.length === 0) {
        list.innerHTML = `<div class="empty-state">No patients waiting in triage queue.</div>`;
        return;
    }
    list.innerHTML = tickets.map(t => `
        <div class="queue-item">
            <div>
                <div class="patient-main">#${t.patientId} ${esc(t.patientName)}</div>
                <div class="patient-sub">${esc(t.symptoms)} · seq ${t.sequence}</div>
            </div>
            ${priorityBadge(t.priority)}
        </div>
    `).join("");
}

function renderActivities(events) {
    const feed = document.getElementById("activityFeed");
    const filtered = events.filter(ev => {
        if (state.logCategory === "ALL") {
            return true;
        }
        return ev.category === state.logCategory;
    });

    if (filtered.length === 0) {
        feed.innerHTML = `<div class="empty-state">No thread events recorded yet.</div>`;
        return;
    }

    feed.innerHTML = filtered.map(ev => {
        const cls = "source-" + ev.category.toLowerCase();
        return `
            <div class="activity-item">
                <div class="activity-top">
                    <span class="activity-source ${cls}">[${esc(ev.source)}]</span>
                    <span class="activity-time">${esc(ev.time)}</span>
                </div>
                <div class="activity-msg">${esc(ev.message)}</div>
            </div>
        `;
    }).join("");
}

function renderAdmissions(admissions) {
    const list = document.getElementById("admissionsList");
    document.getElementById("admissionCountPill").textContent = admissions.length;
    if (admissions.length === 0) {
        list.innerHTML = `<div class="empty-state">No ward admissions committed yet.</div>`;
        return;
    }
    list.innerHTML = admissions.map(a => `
        <div class="admission-item">
            <div>
                <div class="patient-main">#${a.patientId} ${esc(a.patientName)}</div>
                <div class="patient-sub">${esc(a.admittedByThread)} · ${esc(a.admittedAt)}</div>
            </div>
            <span class="badge ${a.wardName === "ICU" ? "badge-critical" : "badge-treated"}">${esc(a.wardName)}</span>
        </div>
    `).join("");
}

function openModal(id) {
    document.getElementById(id).classList.remove("hidden");
}

function closeModal(id) {
    document.getElementById(id).classList.add("hidden");
}

function openAdmitModal(patientId) {
    const d = state.data;
    if (!d) {
        return;
    }
    const patient = d.patients.find(p => p.id === patientId);
    if (!patient) {
        return;
    }
    state.admitPatient = patient;
    document.getElementById("admitPatientSummary").innerHTML = `
        <strong>#${patient.id} ${esc(patient.name)}</strong> · ${priorityBadge(patient.priority)}
        <div class="patient-sub" style="margin-top:4px;">Symptoms: ${esc(patient.symptoms)}</div>
    `;
    renderWardChoices(d.wards);
    openModal("admitModal");
}

function renderWardChoices(wards) {
    const grid = document.getElementById("wardChoiceGrid");
    grid.innerHTML = wards.map(w => `
        <button class="ward-choice ${state.selectedWard === w.name ? "selected" : ""}" data-ward="${esc(w.name)}" type="button">
            <div class="ward-choice-title">${esc(w.name)} Ward</div>
            <div class="ward-choice-meta">${w.availableBeds} / ${w.totalBeds} beds free</div>
        </button>
    `).join("");
}

function wireEvents() {
    document.getElementById("btnOpenRegister").addEventListener("click", () => {
        document.getElementById("registerForm").reset();
        setPrioritySelection("NORMAL");
        openModal("registerModal");
        setTimeout(() => document.getElementById("regName").focus(), 40);
    });

    document.querySelectorAll("[data-close]").forEach(btn => {
        btn.addEventListener("click", () => closeModal(btn.dataset.close));
    });

    document.querySelectorAll(".modal-backdrop").forEach(backdrop => {
        backdrop.addEventListener("click", ev => {
            if (ev.target === backdrop) {
                backdrop.classList.add("hidden");
            }
        });
    });

    document.querySelectorAll(".chip").forEach(chip => {
        chip.addEventListener("click", () => {
            document.getElementById("regSymptoms").value = chip.dataset.symptom;
            setPrioritySelection(chip.dataset.priority);
        });
    });

    document.getElementById("priorityPicker").addEventListener("click", ev => {
        const btn = ev.target.closest("[data-priority]");
        if (btn) {
            setPrioritySelection(btn.dataset.priority);
        }
    });

    document.getElementById("registerForm").addEventListener("submit", async ev => {
        ev.preventDefault();
        const name = document.getElementById("regName").value.trim();
        const symptoms = document.getElementById("regSymptoms").value.trim();
        if (!name) {
            return;
        }
        const submitBtn = document.getElementById("btnSubmitRegister");
        submitBtn.disabled = true;
        try {
            const res = await fetch("/api/patients", {
                method: "POST",
                headers: { "Content-Type": "application/json" },
                body: JSON.stringify({ name, symptoms, priority: state.selectedPriority })
            });
            const data = await res.json();
            if (!res.ok) {
                showToast(data.message || "Could not register patient.", true);
            } else {
                closeModal("registerModal");
                showToast(data.message);
                await fetchState();
            }
        } catch (_) {
            showToast("Network error while registering patient.", true);
        } finally {
            submitBtn.disabled = false;
        }
    });

    document.getElementById("patientsBody").addEventListener("click", ev => {
        const btn = ev.target.closest("[data-admit-id]");
        if (btn) {
            openAdmitModal(Number(btn.dataset.admitId));
        }
    });

    document.getElementById("wardChoiceGrid").addEventListener("click", ev => {
        const choice = ev.target.closest("[data-ward]");
        if (choice && state.data) {
            state.selectedWard = choice.dataset.ward;
            renderWardChoices(state.data.wards);
        }
    });

    document.getElementById("admitForm").addEventListener("submit", async ev => {
        ev.preventDefault();
        if (!state.admitPatient) {
            return;
        }
        const btn = document.getElementById("btnCommitAdmit");
        btn.disabled = true;
        try {
            const res = await fetch("/api/admissions", {
                method: "POST",
                headers: { "Content-Type": "application/json" },
                body: JSON.stringify({
                    patientId: state.admitPatient.id,
                    wardName: state.selectedWard
                })
            });
            const data = await res.json();
            closeModal("admitModal");
            showToast(data.message, !res.ok);
            await fetchState();
        } catch (_) {
            showToast("Failed to execute admission transaction.", true);
        } finally {
            btn.disabled = false;
        }
    });

    document.getElementById("btnDemo").addEventListener("click", async () => {
        try {
            const res = await fetch("/api/demo", { method: "POST" });
            const data = await res.json();
            showToast(data.message, !res.ok);
            await fetchState();
        } catch (_) {
            showToast("Failed to start concurrency simulation.", true);
        }
    });

    document.getElementById("btnReset").addEventListener("click", async () => {
        try {
            const res = await fetch("/api/reset", { method: "POST" });
            const data = await res.json();
            showToast(data.message, !res.ok);
            await fetchState();
        } catch (_) {
            showToast("Failed to reset database.", true);
        }
    });

    document.getElementById("statusFilter").addEventListener("click", ev => {
        const btn = ev.target.closest("[data-filter]");
        if (!btn) {
            return;
        }
        document.querySelectorAll("#statusFilter .seg-btn").forEach(b => b.classList.remove("active"));
        btn.classList.add("active");
        state.statusFilter = btn.dataset.filter;
        renderAll();
    });

    document.getElementById("logFilter").addEventListener("click", ev => {
        const btn = ev.target.closest("[data-cat]");
        if (!btn) {
            return;
        }
        document.querySelectorAll("#logFilter .seg-btn").forEach(b => b.classList.remove("active"));
        btn.classList.add("active");
        state.logCategory = btn.dataset.cat;
        renderAll();
    });

    document.getElementById("searchInput").addEventListener("input", ev => {
        state.search = ev.target.value;
        renderAll();
    });
}

function setPrioritySelection(priority) {
    state.selectedPriority = priority;
    document.querySelectorAll("#priorityPicker .seg-btn").forEach(b => {
        b.classList.toggle("active", b.dataset.priority === priority);
    });
}

wireEvents();
fetchState();
setInterval(fetchState, 350);
