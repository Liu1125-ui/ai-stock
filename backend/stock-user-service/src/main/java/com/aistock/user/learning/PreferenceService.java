package com.aistock.user.learning;

import com.aistock.common.BusinessException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static com.aistock.user.learning.LearningRecords.*;

/** 01 使用偏好：默认新手/通俗，支持首次跳过、修改与恢复默认；只影响界面与学习推荐，不改权限或历史。 */
@Service
public class PreferenceService {
    public static final String DEFAULT_HOME_MODE="BEGINNER";
    public static final String DEFAULT_EXPLANATION_STYLE="PLAIN";
    public static final Set<String> HOME_MODES=Set.of("BEGINNER","PRO","HOLDINGS","RESEARCH");
    public static final Set<String> EXPLANATION_STYLES=Set.of("PLAIN","PRO");
    private static final String SELECT="SELECT home_mode,explanation_style,onboarding_state,revision FROM user_preference WHERE user_id=?";
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final Clock clock;

    public PreferenceService(JdbcTemplate db,PlatformTransactionManager manager,Clock clock){
        this.db=db;this.clock=clock;this.tx=new TransactionTemplate(manager);
    }

    private record Row(String homeMode,String explanationStyle,String onboardingState,long revision){}

    public PreferenceView view(UUID owner){
        List<Row> rows=db.query(SELECT,(rs,n)->new Row(rs.getString(1),rs.getString(2),rs.getString(3),rs.getLong(4)),owner.toString());
        return rows.isEmpty()?defaults():toView(rows.get(0));
    }

    public PreferenceView save(UUID owner,String homeMode,String explanationStyle,long revision){
        if(homeMode==null||!HOME_MODES.contains(homeMode)||explanationStyle==null||!EXPLANATION_STYLES.contains(explanationStyle)||revision<0)
            throw invalid("偏好选项无效");
        return tx.execute(status->{
            lock(owner);
            Row row=load(owner);
            checkRevision(row,revision);
            return write(owner,homeMode,explanationStyle,"SAVED",(row==null?0:row.revision())+1);
        });
    }

    public PreferenceView skip(UUID owner){
        return tx.execute(status->{
            lock(owner);
            Row row=load(owner);
            if(row!=null&&!"PENDING".equals(row.onboardingState()))return toView(row);
            String mode=row==null?DEFAULT_HOME_MODE:row.homeMode();
            String style=row==null?DEFAULT_EXPLANATION_STYLE:row.explanationStyle();
            return write(owner,mode,style,"SKIPPED",(row==null?0:row.revision())+1);
        });
    }

    public PreferenceView reset(UUID owner,long revision){
        if(revision<0)throw invalid("偏好版本无效");
        return tx.execute(status->{
            lock(owner);
            Row row=load(owner);
            checkRevision(row,revision);
            return write(owner,DEFAULT_HOME_MODE,DEFAULT_EXPLANATION_STYLE,"SAVED",(row==null?0:row.revision())+1);
        });
    }

    private Row load(UUID owner){
        return db.query(SELECT+" FOR UPDATE",(rs,n)->new Row(rs.getString(1),rs.getString(2),rs.getString(3),rs.getLong(4)),owner.toString())
                .stream().findFirst().orElse(null);
    }
    private void lock(UUID owner){
        List<String> rows=db.query("SELECT user_id FROM user_account WHERE user_id=? FOR UPDATE",(rs,n)->rs.getString(1),owner.toString());
        if(rows.isEmpty())throw new BusinessException("AUTH_REQUIRED","请先登录",HttpStatus.UNAUTHORIZED);
    }
    private void checkRevision(Row row,long revision){
        long current=row==null?0:row.revision();
        if(revision!=current)throw new BusinessException("REVISION_CONFLICT","偏好已更新，请刷新后重试",HttpStatus.CONFLICT);
    }
    private PreferenceView write(UUID owner,String homeMode,String explanationStyle,String onboardingState,long revision){
        LocalDateTime now=LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC);
        int updated=db.update("UPDATE user_preference SET home_mode=?,explanation_style=?,onboarding_state=?,revision=?,updated_at=? WHERE user_id=?",
                homeMode,explanationStyle,onboardingState,revision,now,owner.toString());
        if(updated==0){
            db.update("INSERT INTO user_preference(user_id,home_mode,explanation_style,onboarding_state,revision,updated_at) VALUES (?,?,?,?,?,?)",
                    owner.toString(),homeMode,explanationStyle,onboardingState,revision,now);
        }
        return new PreferenceView(homeMode,explanationStyle,onboardingState,customized(homeMode,explanationStyle),revision);
    }
    private static boolean customized(String homeMode,String explanationStyle){
        return !DEFAULT_HOME_MODE.equals(homeMode)||!DEFAULT_EXPLANATION_STYLE.equals(explanationStyle);
    }
    private static PreferenceView defaults(){
        return new PreferenceView(DEFAULT_HOME_MODE,DEFAULT_EXPLANATION_STYLE,"PENDING",false,0);
    }
    private static PreferenceView toView(Row row){
        return new PreferenceView(row.homeMode(),row.explanationStyle(),row.onboardingState(),customized(row.homeMode(),row.explanationStyle()),row.revision());
    }
    private static BusinessException invalid(String message){
        return new BusinessException("PREFERENCE_INPUT_INVALID",message,HttpStatus.UNPROCESSABLE_ENTITY);
    }
}
