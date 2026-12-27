const emptyConnectionForm = () => ({name:'',protocol:'JDBC',dbType:'ORACLE',endpoint:'',driver:'oracle.jdbc.OracleDriver',username:'',credentialRef:'',host:'',port:1521,database:'',oracleMode:'SERVICE',inputMode:'simple'});
window.EtlWorkspace = {
  data() {
    return {
      oracleEnabled: false, connections: [], plans: [], runs: [], etlPlanId: '',
      comparison: null, comparisonLoading: false, comparisonError: '', comparisonRequest: 0,
      comparisonQuery: '', comparisonDifferencesOnly: false,
      comparisonLabels: {MATCH:'일치', SOURCE_ONLY:'대상에 없음', TARGET_ONLY:'대상에만 존재', VALUE_MISMATCH:'값 불일치'},
      connectionForm: emptyConnectionForm(), connectionPresets: [],
      planForm: {name:'', track:'ORACLE_TIBERO', sourceId:'', targetId:'', mappingIds:[], batchSize:1000, note:''},
      etlLabels: {DRAFT:'계획 저장', READY:'수행 준비', BLOCKED:'점검 보류', RUNNING:'수행 중', COMPLETED:'이관 완료', FAILED:'수행 실패', VERIFIED:'검증 일치', MISMATCH:'검증 불일치'},
    };
  },
  computed: {
    isEtl() { return this.view.startsWith('etl-'); },
    connectionPreview() {
      const c=this.connectionForm;
      if(c.protocol==='ODBC' || c.inputMode==='advanced') return c.endpoint;
      if(c.dbType==='SQLITE') return c.database ? 'jdbc:sqlite:'+c.database : '';
      if(!c.host || !c.database) return '';
      const host=c.host.includes(':') && !c.host.startsWith('[') ? '['+c.host+']' : c.host;
      const port=c.port || this.connectionPresets.find(p=>p.dbType===c.dbType)?.port;
      return c.dbType==='ORACLE'
        ? c.oracleMode==='SID' ? 'jdbc:oracle:thin:@'+host+':'+port+':'+c.database : 'jdbc:oracle:thin:@//'+host+':'+port+'/'+c.database
        : 'jdbc:tibero:thin:@'+host+':'+port+':'+c.database;
    },
    etlDescription() {
      return {'etl-plans':'승인된 매핑 버전과 원본·대상 연결을 묶어 이관 계획을 저장합니다.',
        'etl-validation':'사전 준비 상태를 점검하고, 실습 이관 후 원본·대상 건수와 값을 비교합니다.',
        'etl-execution':'점검을 통과한 SQLite 또는 Oracle Free 실습 계획을 수행하고 실행 이력을 확인합니다.',
        'etl-connections':'JDBC URL 또는 ODBC DSN으로 원본·대상 연결 정보를 관리합니다.'}[this.view] || '';
    },
    currentPlan() { return this.plans.find(p=>String(p.id)===String(this.etlPlanId)); },
    planRuns() { return this.runs.filter(r=>String(r.plan_id)===String(this.etlPlanId)); },
    approvedMappings() { return this.rows.filter(r=>r.status==='APPROVED' && r.track===this.planForm.track); },
    canDemoRun() { return this.currentPlan?.status==='READY'; },
    comparisonRows() {
      const q=this.comparisonQuery.trim().toLowerCase();
      return (this.comparison?.rows || []).filter(row=>(!this.comparisonDifferencesOnly || row.status!=='MATCH') &&
        (!q || row.key.toLowerCase().includes(q)));
    },
    isDemoComparison() {
      const plan=this.currentPlan;
      if(!plan) return false;
      const source=this.connections.find(c=>c.id===plan.source_id);
      const target=this.connections.find(c=>c.id===plan.target_id);
      return Boolean(source?.demo_group && source.demo_group===target?.demo_group && source.demo_role==='source' && target.demo_role==='target' &&
        ((plan.mappings.length===1 && plan.mappings[0].owner==='demo-fixture') || (plan.mappings.length===5 && plan.mappings.every(m=>m.owner==='oracle-fixture'))));
    },
  },
  watch: {
    currentPlan() { if(this.view==='etl-validation') this.loadComparison(); },
    etlPlanId() { this.comparisonQuery=''; this.comparisonDifferencesOnly=false; },
  },
  methods: {
    comparisonValue(value) {
      if(value===null) return '';
      try {
        const row=JSON.parse(value);
        const labels={acctNo:'계좌번호',customerName:'고객명',balance:'잔액',openedAt:'개설일시',note:'메모'};
        return Object.entries(labels).map(([key,label])=>label+': '+(row[key]===null ? 'NULL' : row[key])).join('\n');
      } catch { return value; }
    },
    emptyProfile() { return emptyConnectionForm(); },
    applyConnectionPreset(type,protocol=this.connectionForm.protocol) {
      const preset=this.connectionPresets.find(p=>p.dbType===type);
      if(!preset) return;
      this.connectionForm={...this.connectionForm,dbType:type,protocol,port:preset.port,driver:protocol==='JDBC'?preset.driver:'',endpoint:'',inputMode:'simple'};
    },
    copyConnection(connection) {
      this.connectionForm={...emptyConnectionForm(),name:(connection.name+' 복사').slice(0,100),protocol:connection.protocol,dbType:connection.db_type,
        endpoint:connection.endpoint,driver:connection.driver,username:connection.username,credentialRef:connection.credential_ref,
        host:connection.host || '',port:connection.port || this.connectionPresets.find(p=>p.dbType===connection.db_type)?.port || null,
        database:connection.database || '',oracleMode:connection.oracleMode || 'SERVICE',inputMode:connection.inputMode || 'advanced'};
      this.notice='프로필을 입력 양식에 복사했습니다. 연결 이름과 접속 정보를 수정한 뒤 새 프로필로 저장하세요.';
      this.$nextTick(()=>this.$refs.connectionName?.focus());
    },
    async loadComparison() {
      const request=++this.comparisonRequest;
      const id=this.etlPlanId;
      this.comparison=null; this.comparisonError=''; this.comparisonLoading=false;
      if(!this.isDemoComparison) return;
      this.comparisonLoading=true;
      try {
        const result=await api('/api/etl/plans/'+id+'/comparison');
        if(request===this.comparisonRequest) this.comparison=result;
      } catch(e) {
        if(request===this.comparisonRequest) this.comparisonError=e.message;
      } finally {
        if(request===this.comparisonRequest) this.comparisonLoading=false;
      }
    },
    async loadEtl() {
      try {
        const [connections, plans, runs, presets, sandbox] = await Promise.all([api('/api/etl/connections'),api('/api/etl/plans'),api('/api/etl/runs'),api('/api/etl/connection-presets'),api('/api/etl/sandbox-status')]);
        this.oracleEnabled=sandbox.oracleEnabled; this.connections=connections; this.plans=plans; this.runs=runs; this.connectionPresets=presets;
        const selected=this.etlPlanId || new URLSearchParams(location.search).get('plan');
        this.etlPlanId=plans.some(p=>String(p.id)===String(selected)) ? selected : plans[0]?.id || '';
      } catch(e) { this.error=e.message; }
    },
    async etlAction(action) {
      if(this.busy) return;
      this.busy=true; this.error=''; this.notice='';
      try { await action(); } catch(e) { this.error=e.message; } finally { this.busy=false; }
    },
    postEtl(path,body) {
      return api('/api/etl'+path,{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(body || {})});
    },
    saveConnection() {
      return this.etlAction(async()=>{
        const form=this.connectionForm;
        await this.postEtl('/connections',{...form,endpoint:this.connectionPreview,host:form.protocol==='JDBC' && form.inputMode==='simple' && form.dbType!=='SQLITE' ? form.host : '',
          database:form.protocol==='JDBC' && form.inputMode==='simple' ? form.database : '',port:form.protocol==='JDBC' && form.inputMode==='simple' && form.dbType!=='SQLITE' ? form.port : null});
        this.connectionForm=emptyConnectionForm();
        this.notice='연결 프로필을 저장했습니다. 실제 접속 테스트는 수행하지 않았습니다.';
        await this.loadEtl();
      });
    },
    savePlan() {
      return this.etlAction(async()=>{
        const plan=await this.postEtl('/plans',this.planForm);
        this.etlPlanId=plan.id;
        this.planForm={name:'',track:'ORACLE_TIBERO',sourceId:'',targetId:'',mappingIds:[],batchSize:1000,note:''};
        this.notice='승인 매핑 버전을 고정한 계획을 저장했습니다.';
        await this.loadEtl();
      });
    },
    deletePlan(plan) {
      if(this.busy || plan.status==='RUNNING' || !confirm('“'+plan.name+'” 계획을 삭제할까요? 목록에서 제거되며, 계획과 실행 이력은 DB에 보존됩니다. 원본·대상 데이터는 유지됩니다.')) return;
      return this.etlAction(async()=>{
        await api('/api/etl/plans/'+plan.id,{method:'DELETE'});
        if(String(this.etlPlanId)===String(plan.id)) this.etlPlanId='';
        const url=new URL(location.href);
        if(url.searchParams.get('plan')===String(plan.id)) {
          url.searchParams.delete('plan');
          history.replaceState(null,'',url);
        }
        await this.loadEtl();
        this.notice='이관 계획을 삭제했습니다.';
      });
    },
    prepareOracleDemo() {
      return this.etlAction(async()=>{
        const demo=await this.postEtl('/oracle-demo');
        const plan=await this.postEtl('/plans',{name:'Oracle Free 실습 · '+new Date().toLocaleString('ko-KR'),
          track:'ORACLE_TIBERO',sourceId:demo.sourceId,targetId:demo.targetId,mappingIds:demo.mappingIds,batchSize:5,
          note:'Oracle Free 원본·대상 스키마 실습 · 계좌번호/이름/금액/날짜/NULL · 건수·값·SHA-256 검증 · Tibero 연결 아님'});
        this.etlPlanId=plan.id;
        await this.load(); await this.loadEtl();
        this.notice='Oracle Free 연결과 5개 컬럼 승인 매핑으로 실습 계획을 저장했습니다. 이관 검증에서 사전 점검하세요.';
      });
    },
    prepareDemo() {
      return this.etlAction(async()=>{
        const demo=await this.postEtl('/demo');
        const plan=await this.postEtl('/plans',{name:'SQLite 모의 이관 · '+new Date().toLocaleString('ko-KR'),track:'ORACLE_TIBERO',sourceId:demo.sourceId,targetId:demo.targetId,mappingIds:[demo.mappingId],batchSize:5,note:'합성 계좌번호 12건 · 앞자리 0 보존 · SQLite 실습 전용'});
        this.etlPlanId=plan.id;
        await this.load(); await this.loadEtl();
        this.notice='모의 원본 12건과 빈 대상 DB, 승인 매핑을 준비하고 실습 계획을 저장했습니다. 이관 검증에서 사전 점검하세요.';
      });
    },
    checkPlan() {
      return this.etlAction(async()=>{
        const result=await this.postEtl('/plans/'+this.etlPlanId+'/check');
        this.notice=result.check_message; await this.loadEtl();
      });
    },
    executePlan() {
      if(!this.canDemoRun || !confirm('선택한 실습 대상 DB에 데이터를 복사할까요?')) return;
      return this.etlAction(async()=>{
        const result=await this.postEtl('/plans/'+this.etlPlanId+'/execute');
        if(result.status==='FAILED') this.error=result.message; else this.notice=result.message;
        await this.loadEtl();
      });
    },
    validatePlan() {
      return this.etlAction(async()=>{
        const result=await this.postEtl('/plans/'+this.etlPlanId+'/validate');
        this.notice=result.message; await this.loadEtl();
      });
    },
    goEtl(page) { location.href='/etl/'+page+(this.etlPlanId?'?plan='+encodeURIComponent(this.etlPlanId):''); },
  },
};
