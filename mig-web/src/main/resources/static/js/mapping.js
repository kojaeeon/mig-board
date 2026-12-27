const root = document.querySelector("#app");
const csrfHeader = document.querySelector('meta[name="_csrf_header"]').content;
const csrfToken = document.querySelector('meta[name="_csrf"]').content;
const fields = [
  "track",
  "sourceTable",
  "sourceColumn",
  "targetTable",
  "targetColumn",
  "businessName",
  "transformRule",
];
const emptyForm = () => ({
  track: "ORACLE_TIBERO",
  sourceTable: "",
  sourceColumn: "",
  targetTable: "",
  targetColumn: "",
  businessName: "",
  transformRule: "",
});
async function api(url, options = {}) {
  const headers = {
    Accept: "application/json",
    [csrfHeader]: csrfToken,
    ...(options.headers || {}),
  };
  let response = await fetch(url, { ...options, headers });
  if (response.redirected || response.status === 401)
    throw new Error("로그인이 만료되었습니다. 페이지를 다시 열어주세요.");
  if (!response.ok) {
    const body = await response.json().catch(() => ({}));
    throw new Error(body.message || "요청 실패 (" + response.status + ")");
  }
  return response.status === 204 ? null : response.json();
}
Vue.createApp({
  mixins: [window.EtlWorkspace, window.AccountWorkspace],
  components: { MappingGrid: window.MappingGrid },
  data() {
    return {
      role: root.dataset.role,
      username: root.dataset.username,
      rows: [],
      history: [],
      selected: null,
      tracks: [
        { value: "ORACLE_TIBERO", label: "Oracle → Tibero" },
        { value: "TIBERO_UPGRADE", label: "Tibero 버전 전환" },
      ],
      statuses: {
        DRAFT: "작성 중",
        SUBMITTED: "검토 대기",
        APPROVED: "승인",
        RETURNED: "반려",
      },
      track: "",
      status: "",
      query: "",
      view: root.dataset.page.startsWith("etl-") || root.dataset.page==='admin-accounts' ? root.dataset.page : root.dataset.page === "dashboard" ? "dashboard" :
        (["approved", "history"].includes(new URLSearchParams(location.search).get("view"))
          ? new URLSearchParams(location.search).get("view") : "all"),
      form: emptyForm(),
      editing: false,
      busy: false,
      error: "",
      notice: "",
      reviewNote: "",
    };
  },
  computed: {
    roleLabel() {
      return (
        { ADMIN: "관리자", BUSINESS: "업무 담당자" }[
          this.role
        ] || this.role
      );
    },
    pageTitle() {
      return {
        "admin-accounts": "업무 담당자 계정 관리",
        "etl-plans": "이관 계획",
        "etl-validation": "이관 검증",
        "etl-execution": "이관 수행",
        "etl-connections": "DB 연결 설정",
        dashboard: "이관 대시보드",
        all: "AS-IS / TO-BE 매핑",
        approved: "승인본 / ETL 전달",
        history: "변경 이력 조회",
      }[this.view];
    },
    filtered() {
      const q = this.query.toLowerCase();
      return this.rows.filter(
        (r) =>
          (!this.track || r.track === this.track) &&
          (this.view === "approved"
            ? r.status === "APPROVED"
            : !this.status || r.status === this.status) &&
          (!q ||
            [
              r.businessName,
              r.sourceTable,
              r.sourceColumn,
              r.targetTable,
              r.targetColumn,
              r.transformRule,
            ]
              .join(" ")
              .toLowerCase()
              .includes(q)),
      );
    },
    excelDownloadUrl() {
      return "/api/xlsx/export?" + new URLSearchParams({
        track: this.track,
        status: this.view === "approved" ? "APPROVED" : this.status,
        query: this.query,
      }).toString();
    },
    canEdit() {
      return (
        this.selected &&
        this.selected.owner === (root.dataset.ownerKey || this.username) &&
        ["BUSINESS", "ADMIN"].includes(this.role) &&
        ["DRAFT", "RETURNED"].includes(this.selected.status)
      );
    },
    canReview() {
      return (
        this.selected &&
        this.role === "ADMIN" &&
        this.selected.status === "SUBMITTED"
      );
    },
  },
  methods: {
    trackProgress(track) {
      const rows = this.rows.filter(r => r.track === track);
      return rows.length ? Math.round(rows.filter(r => r.status === "APPROVED").length / rows.length * 100) : 0;
    },
    count(s) {
      return this.rows.filter((r) => r.status === s).length;
    },
    async load() {
      try {
        this.rows = await api("/api/mappings");
        if (this.selected) {
          const r = this.rows.find((x) => x.id === this.selected.id);
          if (r) await this.select(r);
          else this.selected = null;
        }
      } catch (e) {
        this.error = e.message;
      }
    },
    async select(row) {
      this.selected = row;
      this.reviewNote = "";
      this.history = [];
      const id = row.id;
      try {
        const h = await api("/api/mappings/" + id + "/history");
        if (this.selected?.id === id) this.history = h;
      } catch (e) {
        this.error = e.message;
      }
    },
    clearFilters() {
      this.track = "";
      this.status = "";
      this.query = "";
    },
    setView(view) {
      if (view==='admin-accounts' || this.isAdminPage || view.startsWith("etl-") || this.isEtl || view === "dashboard" || this.view === "dashboard") {
        location.href = view==='admin-accounts' ? '/admin/accounts' : view.startsWith("etl-") ? "/etl/" + view.slice(4) : view === "dashboard" ? "/" : "/mappings" +
          (view === "all" ? "" : "?view=" + view);
        return;
      }
      this.view = view;
      window.history.replaceState(null, "", "/mappings" + (view === "all" ? "" : "?view=" + view));
      this.clearFilters();
      this.selected = null;
    },
    setTrack(track) {
      if (this.view === "dashboard" || this.isEtl || this.isAdminPage) {
        location.href = "/mappings?track=" + encodeURIComponent(track);
        return;
      }
      this.setView("all");
      this.track = track;
    },
    setStatus(status) {
      if (this.view === "dashboard" || this.isEtl || this.isAdminPage) {
        location.href = "/mappings" + (status ? "?status=" + encodeURIComponent(status) : "");
        return;
      }
      this.setView("all");
      this.status = status;
    },
    newMapping() {
      this.form = emptyForm();
      if (this.track) this.form.track = this.track;
      this.error = "";
      this.editing = true;
    },
    editSelected() {
      this.form = { ...this.selected };
      this.error = "";
      this.editing = true;
    },
    closeEdit() {
      if (!this.busy) {
        this.editing = false;
        this.error = "";
      }
    },
    async save() {
      if (this.busy) return;
      this.busy = true;
      this.error = "";
      try {
        const f = this.form;
        const body = Object.fromEntries(fields.map((key) => [key, f[key]]));
        const r = await api(
          "/api/mappings" + (f.id ? "/" + f.id + "?version=" + f.version : ""),
          {
            method: f.id ? "PUT" : "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify(body),
          },
        );
        this.editing = false;
        this.notice = "초안을 저장했습니다.";
        await this.load();
        await this.select(r);
      } catch (e) {
        this.error = e.message;
      } finally {
        this.busy = false;
      }
    },
    async transition(action) {
      if (this.busy || !this.selected) return;
      this.error = "";
      this.notice = "";
      if (action === "return" && !this.reviewNote) {
        this.error = "반려 사유를 입력하세요.";
        return;
      }
      const labels = { submit: "검토 요청", approve: "승인", return: "반려" };
      if (
        !confirm(
          labels[action] +
            "하시겠어요?" +
            (action === "approve" ? " 승인본은 변경할 수 없습니다." : ""),
        )
      )
        return;
      this.busy = true;
      try {
        const r = await api(
          "/api/mappings/" + this.selected.id + "/" + action,
          {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify({
              version: this.selected.version,
              note: this.reviewNote,
            }),
          },
        );
        this.notice = labels[action] + " 완료";
        await this.load();
        await this.select(r);
      } catch (e) {
        this.error = e.message;
      } finally {
        this.busy = false;
      }
    },
    async upload(event) {
      const file = event.target.files?.[0];
      event.target.value = "";
      if (!file) return;
      this.busy = true;
      this.error = "";
      try {
        const data = new FormData();
        data.append("file", file);
        const result = await api("/api/xlsx/import", {
          method: "POST",
          body: data,
        });
        this.notice = result.imported + "건 초안을 등록했습니다.";
        await this.load();
      } catch (e) {
        this.error = e.message;
      } finally {
        this.busy = false;
      }
    },
    formatTime(time) {
      return new Date(time).toLocaleString("ko-KR", { hour12: false });
    },
  },
  mounted() {
    const params = new URLSearchParams(location.search);
    if (this.tracks.some(t => t.value === params.get("track"))) this.track = params.get("track");
    if (Object.hasOwn(this.statuses, params.get("status"))) this.status = params.get("status");
    if(this.isAdminPage) this.loadAccounts(); else this.load();
    if (this.isEtl) this.loadEtl();
  },
}).mount("#app");
