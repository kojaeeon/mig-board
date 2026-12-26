package com.kja.migboard.account;

import jakarta.validation.constraints.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AccountService {
    public record Create(@NotBlank @Pattern(regexp="[a-z][a-z0-9_.-]{2,49}") String username,
        @NotBlank @Size(max=100) String displayName,@NotBlank @Size(min=8,max=72) String password) {}
    public record Update(@NotBlank @Pattern(regexp="[a-z][a-z0-9_.-]{2,49}") String username,
        @NotBlank @Size(max=100) String displayName,@Size(max=72) String password,
        @NotNull Boolean enabled,@Min(1) int version) {}
    public record View(long id,String username,String displayName,boolean enabled,int version,String createdAt,String updatedAt) {}
    private final AccountMapper mapper;
    private final BCryptPasswordEncoder encoder;
    public AccountService(AccountMapper mapper,BCryptPasswordEncoder encoder) { this.mapper=mapper; this.encoder=encoder; }
    public List<View> list() { return mapper.businessAccounts().stream().map(AccountService::view).toList(); }
    @Transactional
    public View create(Create input,String actor) {
        available(input.username()); password(input.password());
        long id=mapper.insert(input.username(),input.displayName().strip(),encoder.encode(input.password()),"BUSINESS",now());
        mapper.reserve(input.username(),id);
        mapper.audit(id,"CREATE",actor,"업무 담당자 계정 등록: "+input.username(),now());
        return view(mapper.find(id));
    }
    @Transactional
    public View update(long id,Update input,String actor) {
        var old=business(id);
        if(!old.username().equals(input.username())) available(input.username());
        String hash=null;
        if(input.password()!=null && !input.password().isEmpty()) { password(input.password()); hash=encoder.encode(input.password()); }
        if(mapper.update(id,input,hash,now())!=1) throw conflict("다른 관리자가 수정했습니다. 새로고침 후 다시 시도하세요.");
        if(!old.username().equals(input.username())) mapper.reserve(input.username(),id);
        mapper.audit(id,"UPDATE",actor,"아이디: "+old.username()+" → "+input.username()+" / 사용: "+input.enabled()+(hash==null?"":" / 비밀번호 변경"),now());
        return view(mapper.find(id));
    }
    @Transactional
    public void delete(long id,int version,String actor) {
        var old=business(id);
        if(mapper.delete(id,version,now())!=1) throw conflict("다른 관리자가 수정했습니다. 새로고침 후 다시 시도하세요.");
        mapper.audit(id,"DELETE",actor,"업무 담당자 계정 삭제: "+old.username(),now());
    }
    public Object history(long id) {
        var account=mapper.find(id);
        if(account==null || !account.role().equals("BUSINESS")) throw missing();
        return mapper.history(id);
    }
    private AccountRecord business(long id) {
        var account=mapper.find(id);
        if(account==null || !account.role().equals("BUSINESS") || account.deletedAt()!=null) throw missing();
        return account;
    }
    private void available(String username) {
        if(mapper.byUsername(username)!=null || mapper.reserved(username)) throw conflict("이미 사용되었거나 예약된 아이디입니다. 다른 아이디를 입력하세요.");
    }
    private static void password(String password) {
        if(password.isBlank() || password.length()<8 || password.getBytes(StandardCharsets.UTF_8).length>72)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"비밀번호는 8자 이상, UTF-8 기준 72바이트 이내로 입력하세요.");
    }
    private static View view(AccountRecord a) { return new View(a.id(),a.username(),a.displayName(),a.enabled(),a.version(),a.createdAt(),a.updatedAt()); }
    private static String now() { return Instant.now().toString(); }
    private static ResponseStatusException conflict(String message) { return new ResponseStatusException(HttpStatus.CONFLICT,message); }
    private static ResponseStatusException missing() { return new ResponseStatusException(HttpStatus.NOT_FOUND,"업무 담당자 계정이 없습니다."); }
}
