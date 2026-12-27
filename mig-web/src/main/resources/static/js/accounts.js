window.AccountWorkspace = {
  data() { return {accounts:[], accountQuery:'', accountForm:{id:null,username:'',displayName:'',password:'',confirmPassword:'',enabled:true,version:1}, accountHistory:[], accountHistoryRequest:0}; },
  computed: {
    isAdminPage() { return this.view==='admin-accounts'; },
    filteredAccounts() { const q=this.accountQuery.toLowerCase(); return this.accounts.filter(a=>(a.username+' '+a.displayName).toLowerCase().includes(q)); },
  },
  methods: {
    async loadAccounts() { try { this.accounts=await api('/api/admin/accounts'); } catch(e) { this.error=e.message; } },
    newAccount() { this.accountForm={id:null,username:'',displayName:'',password:'',confirmPassword:'',enabled:true,version:1}; this.accountHistory=[]; ++this.accountHistoryRequest; this.error=''; },
    async selectAccount(account) {
      this.accountForm={...account,password:'',confirmPassword:''}; this.error=''; this.accountHistory=[];
      const request=++this.accountHistoryRequest;
      try { const history=await api('/api/admin/accounts/'+account.id+'/history'); if(request===this.accountHistoryRequest) this.accountHistory=history; }
      catch(e) { if(request===this.accountHistoryRequest) this.error=e.message; }
    },
    async saveAccount() {
      if(this.busy) return;
      const f=this.accountForm;
      if(f.password!==f.confirmPassword) { this.error='비밀번호 확인 값이 다릅니다.'; return; }
      this.busy=true; this.error=''; this.notice='';
      try {
        const saved=await api('/api/admin/accounts'+(f.id?'/'+f.id:''),{method:f.id?'PUT':'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({username:f.username,displayName:f.displayName,password:f.password,enabled:f.enabled,version:f.version})});
        this.accountForm.password=''; this.accountForm.confirmPassword='';
        await this.loadAccounts(); await this.selectAccount(saved);
        this.notice=f.id?'계정 정보를 수정했습니다. 해당 계정은 다시 로그인해야 합니다.':'업무 담당자 계정을 등록했습니다.';
      } catch(e) { this.error=e.message; } finally { this.busy=false; }
    },
    async deleteAccount() {
      const f=this.accountForm;
      if(this.busy || !f.id || !confirm(f.username+' 계정을 삭제할까요? 기존 로그인은 만료되며, 작성한 매핑과 변경 이력은 보존됩니다.')) return;
      this.busy=true; this.error=''; this.notice='';
      try {
        await api('/api/admin/accounts/'+f.id,{method:'DELETE',headers:{'Content-Type':'application/json'},body:JSON.stringify({version:f.version})});
        this.newAccount(); await this.loadAccounts(); this.notice='업무 담당자 계정을 삭제했습니다.';
      } catch(e) { this.error=e.message; } finally { this.busy=false; }
    },
  },
};
