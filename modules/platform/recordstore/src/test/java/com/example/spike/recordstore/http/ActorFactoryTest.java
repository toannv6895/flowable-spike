package com.example.spike.recordstore.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Set;

import org.junit.jupiter.api.Test;

import com.example.spike.kernel.context.CurrentUserContext;
import com.example.spike.recordstore.api.ActorContext;
import tools.jackson.databind.ObjectMapper;

/** Principal rỗng = 403; hai nguồn danh tính lệch = 403 (cổng E4). */
class ActorFactoryTest {

    @Test
    void emptyPrincipalIsForbidden() {
        ActorFactory factory = new ActorFactory(new CurrentUserContext());
        assertThatThrownBy(() -> factory.actor(null, null, null))
                .isInstanceOf(RecordHttpException.class)
                .extracting(e -> ((RecordHttpException) e).status())
                .isEqualTo(403);
        assertThatThrownBy(() -> factory.actor("u1", "  ", null))
                .isInstanceOf(RecordHttpException.class);
        assertThatThrownBy(() -> factory.actor("", "tenant-a", null))
                .isInstanceOf(RecordHttpException.class);
    }

    @Test
    void headersBuildActor() {
        ActorFactory factory = new ActorFactory(new CurrentUserContext());
        ActorContext actor = factory.actor("u1", "tenant-a", "sales, admin");
        assertThat(actor.tenantId()).isEqualTo("tenant-a");
        assertThat(actor.userId()).isEqualTo("u1");
        assertThat(actor.groups()).containsExactlyInAnyOrder("sales", "admin");
    }

    @Test
    void conflictingPrincipalAndHeadersForbidden() {
        CurrentUserContext context = new CurrentUserContext();
        context.set(new CurrentUserContext.Principal("u1", "tenant-a",
                Set.of("sales")));
        ActorFactory factory = new ActorFactory(context);
        assertThatThrownBy(() -> factory.actor("u1", "tenant-b", null))
                .isInstanceOf(RecordHttpException.class);
        assertThat(factory.actor(null, null, null).tenantId())
                .isEqualTo("tenant-a");
    }

    @Test
    void filterJsonDecimalMustBeString() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        var ok = FilterJsonParser.parse(mapper.readTree(
                "{\"field\":\"amount\",\"op\":\"gte\",\"value\":\"100.00\"}"));
        assertThat(ok).isNotNull();
        assertThatThrownBy(() -> FilterJsonParser.parse(mapper.readTree(
                "{\"field\":\"amount\",\"op\":\"gte\",\"value\":100.00}")))
                .hasMessageContaining("dạng chuỗi");
    }
}
