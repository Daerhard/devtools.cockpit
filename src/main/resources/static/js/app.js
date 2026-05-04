const API_BASE = '';

// Tab state: each tab holds its own terminal, websocket, fitAddon, and session info
const tabs = new Map(); // sessionId -> { terminal, fitAddon, websocket, containerEl, tabEl, index }
let activeTabId = null;
let tabCounter = 0;

// Repository navigator state
let allPullRequests = [];          // last fetched PRs (used to compute filtered view + counts)
let repositories = [];             // last fetched repos
let activeRepoFilter = null;       // owner/repo or null = show all
let githubExpanded = false;        // GitHub section collapsed by default
let localFolders = [];             // persisted local folder paths

// ── Initialization ──────────────────────────────────────────────

document.addEventListener('DOMContentLoaded', () => {
    loadRepositories();
    loadPullRequests();
    loadSessionHistory();
    loadLocalFolders();
    setInterval(loadPullRequests, 60000);
    setInterval(loadRepositories, 120000);

    document.getElementById('session-name-input').addEventListener('keydown', (e) => {
        if (e.key === 'Enter') confirmSessionModal();
        if (e.key === 'Escape') cancelSessionModal();
    });

    document.getElementById('folder-path-input').addEventListener('keydown', (e) => {
        if (e.key === 'Enter') confirmAddFolderModal();
        if (e.key === 'Escape') cancelAddFolderModal();
    });
});

// ── Session / Tab Management ────────────────────────────────────

function showSessionNameModal() {
    const input = document.getElementById('session-name-input');
    input.value = '';
    document.getElementById('session-name-modal').style.display = 'flex';
    requestAnimationFrame(() => input.focus());
}

function cancelSessionModal() {
    document.getElementById('session-name-modal').style.display = 'none';
}

function confirmSessionModal() {
    const name = document.getElementById('session-name-input').value.trim() || null;
    document.getElementById('session-name-modal').style.display = 'none';
    createSession(name);
}

function onModalOverlayClick(event) {
    if (event.target === event.currentTarget) cancelSessionModal();
}

async function createSession(name) {
    setSessionStatus('Initializing...', 'initializing');
    disableButton('btn-new-session', true);

    try {
        const res = await fetch(`${API_BASE}/api/sessions`, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ name: name || null }),
        });

        if (!res.ok) {
            const errorText = await res.text();
            throw new Error(`Server error (${res.status}): ${errorText}`);
        }

        const data = await res.json();
        const sessionId = data.sessionId;

        document.getElementById('welcome-screen').style.display = 'none';
        document.getElementById('session-view').style.display = 'flex';

        tabCounter++;
        const tab = createTab(sessionId, tabCounter, data.name);
        tabs.set(sessionId, tab);
        switchTab(sessionId);

        setSessionStatus(data.status, statusClass(data.status));

        if (data.claudeAvailable === false) {
            tab.terminal.writeln('\x1b[31m● Claude Code CLI not found\x1b[0m');
            tab.terminal.writeln('\x1b[33mInstall it: npm install -g @anthropic-ai/claude-code\x1b[0m');
            tab.terminal.writeln('');
            showToast(data.message || 'Claude Code CLI not available', 'error');
        } else {
            connectWebSocket(sessionId);
        }

        showToast('Chat session started', 'success');
        loadSessionHistory();
    } catch (err) {
        setSessionStatus('Error', 'error');
        showToast(`Failed to create session: ${err.message}`, 'error');
    } finally {
        disableButton('btn-new-session', false);
    }
}

function createTab(sessionId, index, name) {
    const tabBar = document.getElementById('tab-bar');
    const tabEl = document.createElement('div');
    tabEl.className = 'tab';
    tabEl.dataset.sessionId = sessionId;
    const label = name || `Session ${index}`;
    tabEl.innerHTML = `<span class="tab-label">${escapeHtml(label)}</span><button class="tab-close" title="Close session">&times;</button>`;
    tabEl.querySelector('.tab-label').addEventListener('click', () => switchTab(sessionId));
    tabEl.querySelector('.tab-close').addEventListener('click', (e) => {
        e.stopPropagation();
        closeTab(sessionId);
    });
    tabBar.appendChild(tabEl);

    const terminalsContainer = document.getElementById('terminals-container');
    const containerEl = document.createElement('div');
    containerEl.className = 'terminal-pane';
    containerEl.dataset.sessionId = sessionId;
    containerEl.style.display = 'none';
    terminalsContainer.appendChild(containerEl);

    const terminal = new window.Terminal({
        theme: {
            background: '#1a1b26',
            foreground: '#c0caf5',
            cursor: '#c0caf5',
            cursorAccent: '#1a1b26',
            selectionBackground: 'rgba(122, 162, 247, 0.3)',
            black: '#15161e',
            red: '#f7768e',
            green: '#9ece6a',
            yellow: '#e0af68',
            blue: '#7aa2f7',
            magenta: '#bb9af7',
            cyan: '#7dcfff',
            white: '#a9b1d6',
            brightBlack: '#414868',
            brightRed: '#f7768e',
            brightGreen: '#9ece6a',
            brightYellow: '#e0af68',
            brightBlue: '#7aa2f7',
            brightMagenta: '#bb9af7',
            brightCyan: '#7dcfff',
            brightWhite: '#c0caf5',
        },
        fontFamily: "'JetBrains Mono', 'Fira Code', 'Cascadia Code', monospace",
        fontSize: 14,
        lineHeight: 1.4,
        cursorBlink: true,
        cursorStyle: 'bar',
        scrollback: 10000,
    });

    const fitAddon = new window.FitAddon.FitAddon();
    terminal.loadAddon(fitAddon);

    const webLinksAddon = new window.WebLinksAddon.WebLinksAddon();
    terminal.loadAddon(webLinksAddon);

    terminal.open(containerEl);

    terminal.writeln('\x1b[1;34m╔══════════════════════════════════════════╗\x1b[0m');
    terminal.writeln('\x1b[1;34m║   Developer Cockpit — Claude Code CLI   ║\x1b[0m');
    terminal.writeln('\x1b[1;34m╚══════════════════════════════════════════╝\x1b[0m');
    terminal.writeln('');
    terminal.writeln('\x1b[90mConnecting to Claude Code...\x1b[0m');
    terminal.writeln('');

    terminal.onData((data) => {
        const tab = tabs.get(sessionId);
        if (tab && tab.websocket && tab.websocket.readyState === WebSocket.OPEN) {
            tab.websocket.send(data);
        }
    });

    return { terminal, fitAddon, websocket: null, containerEl, tabEl, index };
}

function switchTab(sessionId) {
    if (activeTabId && tabs.has(activeTabId)) {
        const prev = tabs.get(activeTabId);
        prev.tabEl.classList.remove('tab-active');
        prev.containerEl.style.display = 'none';
    }

    const tab = tabs.get(sessionId);
    if (!tab) return;

    tab.tabEl.classList.add('tab-active');
    tab.containerEl.style.display = 'block';
    activeTabId = sessionId;

    requestAnimationFrame(() => {
        tab.fitAddon.fit();
        tab.terminal.focus();
        sendTerminalSize(sessionId);
    });
}

async function closeTab(sessionId) {
    const tab = tabs.get(sessionId);
    if (!tab) return;

    try {
        await fetch(`${API_BASE}/api/sessions/${sessionId}`, { method: 'DELETE' });
    } catch (err) {
        console.error('Failed to terminate session:', err);
    }

    if (tab.websocket) tab.websocket.close();
    tab.terminal.dispose();
    tab.tabEl.remove();
    tab.containerEl.remove();
    tabs.delete(sessionId);

    if (tabs.size > 0) {
        const nextId = tabs.keys().next().value;
        switchTab(nextId);
    } else {
        activeTabId = null;
        tabCounter = 0;
        document.getElementById('session-view').style.display = 'none';
        document.getElementById('welcome-screen').style.display = 'flex';
        setSessionStatus('No Session', 'disconnected');
    }
}

// ── WebSocket Connection ────────────────────────────────────────

function connectWebSocket(sessionId) {
    const tab = tabs.get(sessionId);
    if (!tab) return;

    const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
    const wsUrl = `${protocol}//${window.location.host}/ws/terminal?sessionId=${sessionId}`;

    const ws = new WebSocket(wsUrl);
    tab.websocket = ws;

    ws.onopen = () => {
        tab.terminal.writeln('\x1b[32m● Connected to Claude Code session\x1b[0m');
        tab.terminal.writeln('');
        if (activeTabId === sessionId) {
            setSessionStatus('Ready', 'ready');
        }
        sendTerminalSize(sessionId);
    };

    ws.onmessage = (event) => {
        if (event.data instanceof ArrayBuffer) {
            tab.terminal.write(new Uint8Array(event.data));
        } else if (event.data instanceof Blob) {
            event.data.arrayBuffer().then(buf => tab.terminal.write(new Uint8Array(buf)));
        } else {
            tab.terminal.write(event.data);
        }
    };

    ws.onerror = () => {
        tab.terminal.writeln('\x1b[31m● WebSocket error\x1b[0m');
        showToast('WebSocket connection error', 'error');
    };

    ws.onclose = () => {
        tab.terminal.writeln('');
        tab.terminal.writeln('\x1b[33m● Connection closed\x1b[0m');
        if (activeTabId === sessionId) {
            setSessionStatus('Disconnected', 'disconnected');
        }
    };
}

function sendTerminalSize(sessionId) {
    const tab = tabs.get(sessionId);
    if (tab && tab.websocket && tab.websocket.readyState === WebSocket.OPEN && tab.terminal) {
        tab.websocket.send(JSON.stringify({ type: 'resize', cols: tab.terminal.cols, rows: tab.terminal.rows }));
    }
}

window.addEventListener('resize', () => {
    for (const [sessionId, tab] of tabs) {
        tab.fitAddon.fit();
        if (sessionId === activeTabId) {
            sendTerminalSize(sessionId);
        }
    }
});

// ── Session History ─────────────────────────────────────────────

async function loadSessionHistory() {
    const container = document.getElementById('session-history-list');
    try {
        const res = await fetch(`${API_BASE}/api/sessions/history`);
        const history = await res.json();
        if (!history.length) {
            container.innerHTML = '<p class="muted">No previous sessions.</p>';
            return;
        }
        container.innerHTML = history.slice(0, 15).map(entry => {
            const name = entry.name || 'Unnamed session';
            const statusClass = entry.status.toLowerCase();
            const date = entry.terminatedAt || entry.createdAt;
            return `
                <div class="history-entry">
                    <span class="history-name">${escapeHtml(name)}</span>
                    <span class="history-meta">
                        <span class="history-status history-status-${statusClass}">${entry.status}</span>
                        <span class="history-date">${formatTimeAgo(date)}</span>
                        <button class="btn-reopen" data-session-id="${escapeHtml(entry.id)}">Reopen</button>
                    </span>
                </div>`;
        }).join('');

        container.querySelectorAll('.btn-reopen').forEach(btn => {
            btn.addEventListener('click', () => reopenSession(btn.dataset.sessionId));
        });
    } catch (err) {
        container.innerHTML = '<p class="muted">Could not load history.</p>';
    }
}

async function reopenSession(sessionId) {
    if (tabs.has(sessionId)) {
        document.getElementById('welcome-screen').style.display = 'none';
        document.getElementById('session-view').style.display = 'flex';
        switchTab(sessionId);
        showToast('Session already open', 'info');
        return;
    }

    try {
        const res = await fetch(`${API_BASE}/api/sessions/${sessionId}/resume`, { method: 'POST' });
        if (!res.ok) {
            const errorText = await res.text();
            throw new Error(`Server error (${res.status}): ${errorText}`);
        }
        const data = await res.json();

        document.getElementById('welcome-screen').style.display = 'none';
        document.getElementById('session-view').style.display = 'flex';

        tabCounter++;
        const tab = createTab(sessionId, tabCounter, data.name);
        tabs.set(sessionId, tab);
        switchTab(sessionId);
        setSessionStatus(data.status, statusClass(data.status));

        if (data.claudeAvailable === false) {
            tab.terminal.writeln('\x1b[31m● Claude Code CLI not found\x1b[0m');
            showToast(data.message || 'Claude Code CLI not available', 'error');
        } else {
            connectWebSocket(sessionId);
        }

        showToast('Session resumed', 'success');
        loadSessionHistory();
    } catch (err) {
        showToast(`Failed to resume session: ${err.message}`, 'error');
    }
}

// ── Repositories ────────────────────────────────────────────────

async function loadRepositories() {
    try {
        const res = await fetch(`${API_BASE}/api/repositories`);
        const data = await res.json();
        repositories = data.repositories || [];

        const dotEl = document.getElementById('github-status-dot');
        if (dotEl) {
            const connected = data.ghCliAvailable;
            dotEl.className = `status-dot ${connected ? 'status-dot-connected' : 'status-dot-disconnected'}`;
            dotEl.title = connected ? 'Connected to GitHub' : 'GitHub App not connected';
        }

        renderRepositories();
    } catch (err) {
        console.error('Failed to load repositories:', err);
        const container = document.getElementById('repo-list');
        if (container) container.innerHTML = '<p class="muted">Failed to load repositories</p>';
    }
}

function renderRepositories() {
    const container = document.getElementById('repo-list');
    if (!container) return;

    if (repositories.length === 0) {
        container.innerHTML = '<p class="muted">No repositories configured.<br>Set <code>COCKPIT_GITHUB_REPOSITORIES</code> in <code>.env</code>.</p>';
        return;
    }

    container.innerHTML = repositories.map(renderRepoItem).join('');
}

function toggleGitHub() {
    githubExpanded = !githubExpanded;
    const body = document.getElementById('github-body');
    const chevron = document.getElementById('github-chevron');
    body.style.display = githubExpanded ? 'block' : 'none';
    chevron.classList.toggle('expanded', githubExpanded);
}

function renderRepoItem(repo) {
    const isActive = activeRepoFilter === repo.fullName;
    const countBadge = repo.openPrCount > 0
        ? `<span class="repo-pr-count">${repo.openPrCount}</span>`
        : '';

    return `
        <div class="repo-item ${isActive ? 'repo-item-active' : ''}" data-repo="${escapeHtml(repo.fullName)}" onclick="onRepoClick('${escapeHtml(repo.fullName)}')">
            <span class="repo-icon">▸</span>
            <div class="repo-name-wrap">
                <div class="repo-short">${escapeHtml(repo.shortName)}</div>
                <div class="repo-owner">${escapeHtml(repo.owner)}</div>
            </div>
            ${countBadge}
            ${repo.htmlUrl ? `<a href="${escapeHtml(repo.htmlUrl)}" target="_blank" rel="noopener" class="repo-external" title="Open on GitHub" onclick="event.stopPropagation()">↗</a>` : ''}
        </div>
    `;
}

function onRepoClick(fullName) {
    activeRepoFilter = (activeRepoFilter === fullName) ? null : fullName;
    document.getElementById('repo-filter-clear').style.display = activeRepoFilter ? 'inline-block' : 'none';
    renderRepositories();
    renderPullRequests();
}

function clearRepoFilter() {
    activeRepoFilter = null;
    document.getElementById('repo-filter-clear').style.display = 'none';
    renderRepositories();
    renderPullRequests();
}

// ── Local Folders ───────────────────────────────────────────────

async function loadLocalFolders() {
    try {
        const res = await fetch(`${API_BASE}/api/local-folders`);
        const data = await res.json();
        localFolders = data.folders || [];
        renderLocalFolders();
    } catch (err) {
        const container = document.getElementById('local-folders-list');
        if (container) container.innerHTML = '<p class="muted">Failed to load folders</p>';
    }
}

function renderLocalFolders() {
    const container = document.getElementById('local-folders-list');
    if (!container) return;

    if (localFolders.length === 0) {
        container.innerHTML = '<p class="muted">No folders added yet.</p>';
        return;
    }

    container.innerHTML = localFolders.map((folder, index) => {
        const name = folder.split('/').filter(Boolean).pop() || folder;
        return `
            <div class="local-folder-item">
                <div class="local-folder-name-wrap">
                    <div class="local-folder-short">${escapeHtml(name)}</div>
                    <div class="local-folder-path">${escapeHtml(folder)}</div>
                </div>
                <button class="btn-remove-folder" onclick="removeLocalFolder(${index})" title="Remove folder">&times;</button>
            </div>
        `;
    }).join('');
}

async function addLocalFolder(path) {
    try {
        const res = await fetch(`${API_BASE}/api/local-folders`, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ path }),
        });
        const data = await res.json();
        localFolders = data.folders || [];
        renderLocalFolders();
    } catch (err) {
        showToast('Failed to add folder', 'error');
    }
}

async function removeLocalFolder(index) {
    try {
        const res = await fetch(`${API_BASE}/api/local-folders/${index}`, { method: 'DELETE' });
        const data = await res.json();
        localFolders = data.folders || [];
        renderLocalFolders();
    } catch (err) {
        showToast('Failed to remove folder', 'error');
    }
}

function showAddFolderModal() {
    const input = document.getElementById('folder-path-input');
    input.value = '';
    document.getElementById('add-folder-modal').style.display = 'flex';
    requestAnimationFrame(() => input.focus());
}

function cancelAddFolderModal() {
    document.getElementById('add-folder-modal').style.display = 'none';
}

function confirmAddFolderModal() {
    const path = document.getElementById('folder-path-input').value.trim();
    if (!path) return;
    document.getElementById('add-folder-modal').style.display = 'none';
    addLocalFolder(path);
}

function onAddFolderOverlayClick(event) {
    if (event.target === event.currentTarget) cancelAddFolderModal();
}

// ── Pull Requests ───────────────────────────────────────────────

let prLoading = false;

async function loadPullRequests() {
    if (prLoading) return;
    prLoading = true;

    const container = document.getElementById('pr-list');
    const countBadge = document.getElementById('pr-count');

    try {
        const res = await fetch(`${API_BASE}/api/pull-requests`);
        const data = await res.json();

        if (!data.ghCliAvailable) {
            container.innerHTML = '<p class="muted">GitHub App not configured.<br>Set <code>COCKPIT_GITHUB_APP_ID</code>, <code>COCKPIT_GITHUB_APP_PRIVATE_KEY_PATH</code>, and <code>COCKPIT_GITHUB_APP_INSTALLATION_ID</code>.</p>';
            countBadge.style.display = 'none';
            return;
        }

        allPullRequests = data.pullRequests || [];
        renderPullRequests();

        // PR counts feed back into the repo navigator
        loadRepositories();
    } catch (err) {
        console.error('Failed to load PRs:', err);
        container.innerHTML = '<p class="muted">Failed to load PRs</p>';
        countBadge.style.display = 'none';
    } finally {
        prLoading = false;
    }
}

function renderPullRequests() {
    const container = document.getElementById('pr-list');
    const countBadge = document.getElementById('pr-count');
    const titleEl = document.getElementById('pr-list-title');

    titleEl.textContent = activeRepoFilter
        ? `PRs · ${activeRepoFilter.split('/').pop()}`
        : 'Open Pull Requests';

    const visible = activeRepoFilter
        ? allPullRequests.filter(pr => pr.repository === activeRepoFilter)
        : allPullRequests;

    if (visible.length === 0) {
        container.innerHTML = activeRepoFilter
            ? `<p class="muted">No open PRs in ${escapeHtml(activeRepoFilter)}</p>`
            : '<p class="muted">No open pull requests</p>';
        countBadge.style.display = 'none';
        return;
    }

    countBadge.textContent = visible.length;
    countBadge.style.display = 'inline-block';

    const grouped = groupPrsByAuthor(visible);
    container.innerHTML = grouped.map(group => renderAuthorGroup(group)).join('');
}

function groupPrsByAuthor(prs) {
    const map = new Map();
    for (const pr of prs) {
        const key = pr.author;
        if (!map.has(key)) {
            map.set(key, { author: pr.author, avatarUrl: pr.authorAvatarUrl, prs: [] });
        }
        map.get(key).prs.push(pr);
    }
    return Array.from(map.values()).sort((a, b) => a.author.localeCompare(b.author));
}

function renderAuthorGroup(group) {
    const groupId = `pr-group-${group.author.replace(/[^a-zA-Z0-9]/g, '-')}`;
    return `
        <div class="pr-author-group">
            <div class="pr-author-header" onclick="toggleAuthorGroup('${groupId}')">
                <img src="${escapeHtml(group.avatarUrl)}" alt="${escapeHtml(group.author)}" class="pr-avatar" onerror="this.style.display='none'">
                <span class="pr-author-header-name">${escapeHtml(group.author)}</span>
                <span class="pr-author-count">${group.prs.length}</span>
                <span class="pr-author-toggle" id="${groupId}-toggle">▼</span>
            </div>
            <div class="pr-author-prs" id="${groupId}" style="max-height: ${group.prs.length * 120}px">
                ${group.prs.map(pr => renderPrItem(pr)).join('')}
            </div>
        </div>
    `;
}

function toggleAuthorGroup(groupId) {
    const container = document.getElementById(groupId);
    const toggle = document.getElementById(groupId + '-toggle');
    container.classList.toggle('collapsed');
    toggle.classList.toggle('collapsed');
}

function renderPrItem(pr) {
    const ciIcon = getCiIcon(pr.statusCheckRollup);
    const statusBadge = getStatusBadge(pr.displayStatus);
    const labels = pr.labels.map(l => `<span class="pr-label">${escapeHtml(l)}</span>`).join('');
    const timeAgo = formatTimeAgo(pr.updatedAt);
    const repoFull = escapeHtml(pr.repository || pr.repoShortName);
    const repoShort = escapeHtml(pr.repoShortName);
    const hasCopilotReview = pr.reviewers && pr.reviewers.includes('copilot');
    const copilotBtnId = `copilot-btn-${escapeHtml(pr.repository).replace(/[^a-zA-Z0-9]/g, '-')}-${pr.number}`;

    return `
        <a href="${escapeHtml(pr.url)}" target="_blank" class="pr-item pr-status-${pr.displayStatus.toLowerCase()}" title="${escapeHtml(pr.title)}">
            <div class="pr-item-header">
                <span class="pr-repo-name" title="${repoFull}">${repoShort}</span>
                <span class="pr-number">#${pr.number}</span>
                ${statusBadge}
            </div>
            <div class="pr-title">${escapeHtml(pr.title)}</div>
            <div class="pr-meta">
                <span class="pr-status-icons">${ciIcon}</span>
                <span class="pr-time">${timeAgo}</span>
            </div>
            ${labels ? `<div class="pr-labels">${labels}</div>` : ''}
            <div class="pr-actions">
                ${hasCopilotReview
                    ? '<span class="copilot-requested" title="Copilot review requested">Copilot requested</span>'
                    : `<button id="${copilotBtnId}" class="btn-copilot" onclick="requestCopilotReview(event, '${escapeHtml(pr.repository)}', ${pr.number})" title="Request Copilot review">Request Copilot Review</button>`
                }
            </div>
        </a>
    `;
}

async function requestCopilotReview(event, repo, prNumber) {
    event.preventDefault();
    event.stopPropagation();

    const btn = event.target;
    btn.disabled = true;
    btn.textContent = 'Requesting…';

    try {
        const [owner, repoName] = repo.split('/');
        const res = await fetch(`${API_BASE}/api/pull-requests/${owner}/${repoName}/${prNumber}/request-review`, {
            method: 'POST'
        });
        const data = await res.json();

        if (data.success) {
            btn.textContent = 'Copilot requested';
            btn.className = 'copilot-requested';
            showToast(`Copilot review requested on #${prNumber}`, 'success');
        } else {
            btn.disabled = false;
            btn.textContent = 'Request Copilot Review';
            showToast(`Failed: ${data.message}`, 'error');
        }
    } catch (err) {
        btn.disabled = false;
        btn.textContent = 'Request Copilot Review';
        showToast(`Error: ${err.message}`, 'error');
    }
}

function getStatusBadge(displayStatus) {
    switch (displayStatus) {
        case 'DRAFT': return '<span class="pr-status-badge pr-badge-draft">Draft</span>';
        case 'APPROVED': return '<span class="pr-status-badge pr-badge-approved">Approved</span>';
        case 'CHANGES_REQUESTED': return '<span class="pr-status-badge pr-badge-changes">Changes</span>';
        case 'REVIEW_REQUIRED': return '<span class="pr-status-badge pr-badge-review">Review</span>';
        default: return '<span class="pr-status-badge pr-badge-open">Open</span>';
    }
}

function getCiIcon(status) {
    switch (status) {
        case 'SUCCESS': return '<span class="ci-icon ci-success" title="CI passed">●</span>';
        case 'FAILURE': return '<span class="ci-icon ci-failure" title="CI failed">●</span>';
        case 'PENDING': return '<span class="ci-icon ci-pending" title="CI pending">●</span>';
        default: return '<span class="ci-icon ci-unknown" title="CI unknown">○</span>';
    }
}

function formatTimeAgo(dateStr) {
    if (!dateStr) return '';
    const date = new Date(dateStr);
    const now = new Date();
    const diffMs = now - date;
    const diffMins = Math.floor(diffMs / 60000);
    const diffHours = Math.floor(diffMs / 3600000);
    const diffDays = Math.floor(diffMs / 86400000);

    if (diffMins < 1) return 'just now';
    if (diffMins < 60) return `${diffMins}m ago`;
    if (diffHours < 24) return `${diffHours}h ago`;
    if (diffDays < 30) return `${diffDays}d ago`;
    return date.toLocaleDateString();
}

function escapeHtml(str) {
    if (!str) return '';
    const div = document.createElement('div');
    div.textContent = str;
    return div.innerHTML;
}

// ── UI Helpers ──────────────────────────────────────────────────

function setSessionStatus(text, cssClass) {
    const badge = document.getElementById('session-status');
    badge.textContent = text;
    badge.className = `status-badge status-${cssClass}`;
}

function statusClass(status) {
    const map = {
        'INITIALIZING': 'initializing',
        'READY': 'ready',
        'TERMINATED': 'disconnected',
        'ERROR': 'error',
    };
    return map[status] || 'disconnected';
}

function disableButton(id, disabled) {
    document.getElementById(id).disabled = disabled;
}

function showToast(message, type) {
    const existing = document.querySelectorAll('.toast');
    existing.forEach(t => t.remove());

    const toast = document.createElement('div');
    toast.className = `toast toast-${type}`;
    toast.textContent = message;
    document.body.appendChild(toast);

    setTimeout(() => toast.remove(), 5000);
}
