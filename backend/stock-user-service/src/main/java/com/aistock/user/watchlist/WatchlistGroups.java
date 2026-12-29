package com.aistock.user.watchlist;

import com.aistock.common.BusinessException;
import com.aistock.user.session.Identity;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 自选多组归属：一只股票可加入多个组；删除组只清理归属，不动自选、预警、历史与置顶。 */
@Service
public class WatchlistGroups {
    public static final int MAX_IDS = 20;
    public static final int MAX_GROUPS = 20;
    public static final int MAX_GROUP_POINTS = 16;
    private static final String INSTRUMENT = "(SH|SZ)[0-9]{6}|HK[0-9]{5}";

    public record MemberInput(List<String> ids, String group, Boolean add) {}
    public record Group(String name, int count) {}
    public record Label(String id, List<String> groups, boolean pinned) {}
    public record State(List<Group> groups, List<Label> labels) {}

    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final Clock clock;

    @Autowired
    public WatchlistGroups(JdbcTemplate db, PlatformTransactionManager manager, Clock clock) {
        this.db = db;
        this.tx = new TransactionTemplate(manager);
        this.clock = clock;
    }

    public State state(Authentication auth) {
        String user = owner(auth);
        return stateOf(user);
    }

    public State updateMembers(Authentication auth, MemberInput input) {
        String user = owner(auth);
        if (input == null || input.ids() == null || input.group() == null || input.add() == null) throw invalid();
        if (input.ids().isEmpty() || input.ids().size() > MAX_IDS) throw invalid();
        var ids = new LinkedHashSet<String>();
        for (String id : input.ids()) {
            if (id == null || !id.matches(INSTRUMENT) || !ids.add(id)) throw invalid();
        }
        String group = groupName(input.group());
        boolean add = input.add();
        return tx.execute(status -> {
            lockUser(user);
            for (String id : ids) {
                Integer owned = db.queryForObject("SELECT COUNT(*) FROM watchlist WHERE user_id=? AND instrument_id=?",
                        Integer.class, user, id);
                if (owned == null || owned == 0) throw notMember(id);
            }
            if (add) {
                boolean exists = !db.queryForList("SELECT 1 FROM watchlist_group_member WHERE user_id=? AND group_name=? LIMIT 1",
                        Integer.class, user, group).isEmpty();
                if (!exists) {
                    Integer groups = db.queryForObject("SELECT COUNT(DISTINCT group_name) FROM watchlist_group_member WHERE user_id=?",
                            Integer.class, user);
                    if (groups != null && groups >= MAX_GROUPS) throw groupLimit();
                }
                var now = Timestamp.from(clock.instant());
                for (String id : ids) {
                    db.update("INSERT INTO watchlist_group_member(user_id,group_name,instrument_id,created_at) VALUES(?,?,?,?) "
                                    + "ON DUPLICATE KEY UPDATE group_name=group_name",
                            user, group, id, now);
                }
            } else {
                for (String id : ids) {
                    db.update("DELETE FROM watchlist_group_member WHERE user_id=? AND group_name=? AND instrument_id=?",
                            user, group, id);
                }
            }
            return stateOf(user);
        });
    }

    public State deleteGroup(Authentication auth, String input) {
        String user = owner(auth);
        String group = groupName(input);
        return tx.execute(status -> {
            lockUser(user);
            db.update("DELETE FROM watchlist_group_member WHERE user_id=? AND group_name=?", user, group);
            return stateOf(user);
        });
    }

    private State stateOf(String user) {
        var groups = db.query("SELECT group_name,COUNT(*) AS member_count FROM watchlist_group_member "
                        + "WHERE user_id=? GROUP BY group_name ORDER BY group_name",
                (rs, n) -> new Group(rs.getString(1), rs.getInt(2)), user);
        var memberships = new LinkedHashMap<String, List<String>>();
        db.query("SELECT instrument_id,group_name FROM watchlist_group_member WHERE user_id=? ORDER BY instrument_id,group_name",
                rs -> {
                    memberships.computeIfAbsent(rs.getString(1), key -> new ArrayList<>()).add(rs.getString(2));
                }, user);
        var labels = db.query("SELECT w.instrument_id,COALESCE(l.pinned,0) AS pinned FROM watchlist w "
                        + "LEFT JOIN watchlist_label l ON l.user_id=w.user_id AND l.instrument_id=w.instrument_id "
                        + "WHERE w.user_id=? ORDER BY w.instrument_id",
                (rs, n) -> new Label(rs.getString(1), List.copyOf(memberships.getOrDefault(rs.getString(1), List.of())),
                        rs.getBoolean(2)), user);
        return new State(List.copyOf(groups), List.copyOf(labels));
    }

    private static String groupName(String value) {
        if (value == null) throw invalid();
        String name = value.strip();
        int points = name.codePointCount(0, name.length());
        if (points < 1 || points > MAX_GROUP_POINTS || name.chars().anyMatch(Character::isISOControl)) throw invalid();
        return name;
    }

    private void lockUser(String user) {
        db.queryForObject("SELECT user_id FROM user_account WHERE user_id=? FOR UPDATE", String.class, user);
    }

    private String owner(Authentication auth) {
        if (auth == null || !(auth.getPrincipal() instanceof Identity identity))
            throw new BusinessException("AUTH_REQUIRED", "请先登录", HttpStatus.UNAUTHORIZED);
        return identity.userId().toString();
    }

    private static BusinessException invalid() {
        return new BusinessException("VALIDATION_FAILED", "自选分组请求格式不正确：组名 1–16 字、每次 1–20 只自选股", HttpStatus.BAD_REQUEST);
    }
    private static BusinessException notMember(String id) {
        return new BusinessException("WATCHLIST_GROUP_NOT_MEMBER", "股票 " + id + " 不在当前账号的自选列表中，不能调整分组", HttpStatus.CONFLICT);
    }
    private static BusinessException groupLimit() {
        return new BusinessException("WATCHLIST_GROUP_LIMIT", "自选分组最多 " + MAX_GROUPS + " 个，请先删除不再使用的分组", HttpStatus.UNPROCESSABLE_ENTITY);
    }
}
