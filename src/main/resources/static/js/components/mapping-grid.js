// 화면 마크업은 templates/fragments/mapping-grid.html에서 수정합니다.
window.MappingGrid = {
  template: "#mapping-grid-template",
  props: ["rows", "selectedId"],
  emits: ["select"],
  methods: {
    trackLabel(track) {
      return (
        {
          ORACLE_TIBERO: "Oracle → TB",
          TIBERO_UPGRADE: "TB 6 → 7",
          INHOUSE: "내재화",
        }[track] || track
      );
    },
    statusLabel(status) {
      return (
        {
          DRAFT: "작성 중",
          SUBMITTED: "검토 대기",
          APPROVED: "승인",
          RETURNED: "반려",
        }[status] || status
      );
    },
  },
};
