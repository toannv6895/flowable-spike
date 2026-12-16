import java.nio.file.*;
import org.flowable.cmmn.api.*;
import org.flowable.cmmn.engine.*;
import org.flowable.engine.*;
import org.flowable.task.api.Task;

public class Main {
  static int fail = 0;
  static void check(String name, boolean ok, String extra) {
    System.out.println((ok ? "PASS " : "FAIL ") + name + " " + extra);
    if (!ok) fail++;
  }
  public static void main(String[] args) throws Exception {
    String bpmn = Files.readString(Path.of(args[0]));
    String cmmn = Files.readString(Path.of(args[1]));

    ProcessEngine pe = ProcessEngineConfiguration.createStandaloneInMemProcessEngineConfiguration()
        .setAsyncExecutorActivate(false).buildProcessEngine();
    pe.getRepositoryService().createDeployment().addString("loan.bpmn20.xml", bpmn).deploy();
    var pi = pe.getRuntimeService().startProcessInstanceByKey("loanProcess");
    Task t = pe.getTaskService().createTaskQuery().processInstanceId(pi.getId()).singleResult();
    check("bpmn deploy+start, user task active", t != null && "formTask".equals(t.getTaskDefinitionKey()),
        t == null ? "no task" : t.getTaskDefinitionKey());
    check("bpmn assignee from flowable:assignee", t != null && "olivia".equals(t.getAssignee()),
        t == null ? "" : String.valueOf(t.getAssignee()));
    long timers = pe.getManagementService().createTimerJobQuery().processInstanceId(pi.getId()).count();
    check("bpmn boundary timer job created", timers == 1, "timers=" + timers);
    pe.close();

    CmmnEngine ce = CmmnEngineConfiguration.createStandaloneInMemCmmnEngineConfiguration()
        .setAsyncExecutorActivate(false).buildCmmnEngine();
    ce.getCmmnRepositoryService().createDeployment().addString("loan.cmmn", cmmn).deploy();
    var ci = ce.getCmmnRuntimeService().createCaseInstanceBuilder().caseDefinitionKey("loanCase").start();
    var items = ce.getCmmnRuntimeService().createPlanItemInstanceQuery()
        .caseInstanceId(ci.getId()).list();
    items.forEach(i -> System.out.println("  planItem " + i.getPlanItemDefinitionId() + " state=" + i.getState()));
    check("cmmn deploy+start case", ci != null && !items.isEmpty(), "items=" + items.size());
    var listener = items.stream().filter(i -> "eventListener".equals(i.getPlanItemDefinitionId()))
        .findFirst().orElse(null);
    if (listener != null) {
      ce.getCmmnRuntimeService().triggerPlanItemInstance(listener.getId());
      var after = ce.getCmmnRuntimeService().createPlanItemInstanceQuery()
          .caseInstanceId(ci.getId()).list();
      after.forEach(i -> System.out.println("  after trigger " + i.getPlanItemDefinitionId() + " state=" + i.getState()));
      var human = after.stream().filter(i -> "humanTask".equals(i.getPlanItemDefinitionId()))
          .findFirst().orElse(null);
      check("cmmn sentry entry criteria released humanTask",
          human != null && "active".equals(human.getState()),
          human == null ? "missing" : human.getState());
      var tasks = ce.getCmmnTaskService().createTaskQuery().caseInstanceId(ci.getId()).list();
      check("cmmn human task created, assignee olivia",
          tasks.size() == 1 && "olivia".equals(tasks.get(0).getAssignee()),
          tasks.isEmpty() ? "no task" : tasks.get(0).getAssignee());
    } else {
      check("cmmn user event listener present", false, "missing");
    }
    ce.close();
    System.out.println(fail == 0 ? "DEPLOY ALL PASS" : "DEPLOY FAIL=" + fail);
    System.exit(fail == 0 ? 0 : 1);
  }
}
