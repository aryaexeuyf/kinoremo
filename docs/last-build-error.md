# Build error 2026-12-22T18:12:58Z
```
e: file:///home/runner/work/kinoremo/kinoremo/app/src/main/java/com/aptech/kinoremo/MainActivity.kt:112:13 Unresolved reference 'mainHandler'.
e: file:///home/runner/work/kinoremo/kinoremo/app/src/main/java/com/aptech/kinoremo/MainActivity.kt:112:30 Unresolved reference 'a11yWatch'.
e: file:///home/runner/work/kinoremo/kinoremo/app/src/main/java/com/aptech/kinoremo/MainActivity.kt:345:9 Unresolved reference 'mainHandler'.
e: file:///home/runner/work/kinoremo/kinoremo/app/src/main/java/com/aptech/kinoremo/MainActivity.kt:345:26 Unresolved reference 'a11yWatch'.
e: file:///home/runner/work/kinoremo/kinoremo/app/src/main/java/com/aptech/kinoremo/MainActivity.kt:362:13 Unresolved reference 'autoPermStarted'.
e: file:///home/runner/work/kinoremo/kinoremo/app/src/main/java/com/aptech/kinoremo/MainActivity.kt:364:9 Unresolved reference 'autoPermStarted'.
e: file:///home/runner/work/kinoremo/kinoremo/app/src/main/java/com/aptech/kinoremo/MainActivity.kt:366:9 Unresolved reference 'mainHandler'.
e: file:///home/runner/work/kinoremo/kinoremo/app/src/main/java/com/aptech/kinoremo/MainActivity.kt:367:9 Unresolved reference 'mainHandler'.
e: file:///home/runner/work/kinoremo/kinoremo/app/src/main/java/com/aptech/kinoremo/MainActivity.kt:370:9 Unresolved reference 'mainHandler'.
e: file:///home/runner/work/kinoremo/kinoremo/app/src/main/java/com/aptech/kinoremo/MainActivity.kt:382:9 Unresolved reference 'mainHandler'.
e: file:///home/runner/work/kinoremo/kinoremo/app/src/main/java/com/aptech/kinoremo/MainActivity.kt:387:9 Unresolved reference 'mainHandler'.
e: file:///home/runner/work/kinoremo/kinoremo/app/src/main/java/com/aptech/kinoremo/MainActivity.kt:388:9 Unresolved reference 'mainHandler'.
e: file:///home/runner/work/kinoremo/kinoremo/app/src/main/java/com/aptech/kinoremo/MainActivity.kt:508:13 Unresolved reference 'mainHandler'.
e: file:///home/runner/work/kinoremo/kinoremo/app/src/main/java/com/aptech/kinoremo/MainActivity.kt:508:30 Unresolved reference 'a11yWatch'.
	at org.gradle.internal.operations.DefaultBuildOperationRunner.execute(DefaultBuildOperationRunner.java:166)
	at org.gradle.internal.operations.DefaultBuildOperationRunner.execute(DefaultBuildOperationRunner.java:59)
	at org.gradle.internal.operations.DefaultBuildOperationRunner.call(DefaultBuildOperationRunner.java:53)
	at org.gradle.api.internal.tasks.execution.EventFiringTaskExecuter.execute(EventFiringTaskExecuter.java:52)
	at org.gradle.execution.plan.LocalTaskNodeExecutor.execute(LocalTaskNodeExecutor.java:42)
	at org.gradle.execution.taskgraph.DefaultTaskExecutionGraph$InvokeNodeExecutorsAction.execute(DefaultTaskExecutionGraph.java:331)
	at org.gradle.execution.taskgraph.DefaultTaskExecutionGraph$InvokeNodeExecutorsAction.execute(DefaultTaskExecutionGraph.java:318)
	at org.gradle.execution.taskgraph.DefaultTaskExecutionGraph$BuildOperationAwareExecutionAction.lambda$execute$0(DefaultTaskExecutionGraph.java:314)
	at org.gradle.internal.operations.CurrentBuildOperationRef.with(CurrentBuildOperationRef.java:85)
	at org.gradle.execution.taskgraph.DefaultTaskExecutionGraph$BuildOperationAwareExecutionAction.execute(DefaultTaskExecutionGraph.java:314)
	at org.gradle.execution.taskgraph.DefaultTaskExecutionGraph$BuildOperationAwareExecutionAction.execute(DefaultTaskExecutionGraph.java:303)
	at org.gradle.execution.plan.DefaultPlanExecutor$ExecutorWorker.execute(DefaultPlanExecutor.java:459)
	at org.gradle.execution.plan.DefaultPlanExecutor$ExecutorWorker.run(DefaultPlanExecutor.java:376)
	at org.gradle.internal.concurrent.ExecutorPolicy$CatchAndRecordFailures.onExecute(ExecutorPolicy.java:64)
	at org.gradle.internal.concurrent.AbstractManagedExecutor$1.run(AbstractManagedExecutor.java:48)
Caused by: org.jetbrains.kotlin.gradle.tasks.CompilationErrorException: Compilation error. See log for more details
	at org.jetbrains.kotlin.gradle.tasks.TasksUtilsKt.throwExceptionIfCompilationFailed(tasksUtils.kt:21)
	at org.jetbrains.kotlin.compilerRunner.GradleKotlinCompilerWork.run(GradleKotlinCompilerWork.kt:119)
	at org.jetbrains.kotlin.compilerRunner.GradleCompilerRunnerWithWorkers$GradleKotlinCompilerWorkAction.execute(GradleCompilerRunnerWithWorkers.kt:76)
	at org.gradle.workers.internal.DefaultWorkerServer.execute(DefaultWorkerServer.java:63)
	at org.gradle.workers.internal.NoIsolationWorkerFactory$1$1.create(NoIsolationWorkerFactory.java:66)
	at org.gradle.workers.internal.NoIsolationWorkerFactory$1$1.create(NoIsolationWorkerFactory.java:62)
	at org.gradle.internal.classloader.ClassLoaderUtils.executeInClassloader(ClassLoaderUtils.java:100)
	at org.gradle.workers.internal.NoIsolationWorkerFactory$1.lambda$execute$0(NoIsolationWorkerFactory.java:62)
	at org.gradle.workers.internal.AbstractWorker$1.call(AbstractWorker.java:44)
	at org.gradle.workers.internal.AbstractWorker$1.call(AbstractWorker.java:41)
	at org.gradle.internal.operations.DefaultBuildOperationRunner$CallableBuildOperationWorker.execute(DefaultBuildOperationRunner.java:209)
	at org.gradle.internal.operations.DefaultBuildOperationRunner$CallableBuildOperationWorker.execute(DefaultBuildOperationRunner.java:204)
	at org.gradle.internal.operations.DefaultBuildOperationRunner$2.execute(DefaultBuildOperationRunner.java:66)
	at org.gradle.internal.operations.DefaultBuildOperationRunner$2.execute(DefaultBuildOperationRunner.java:59)
	at org.gradle.internal.operations.DefaultBuildOperationRunner.execute(DefaultBuildOperationRunner.java:166)
	at org.gradle.internal.operations.DefaultBuildOperationRunner.execute(DefaultBuildOperationRunner.java:59)
	at org.gradle.internal.operations.DefaultBuildOperationRunner.call(DefaultBuildOperationRunner.java:53)
	at org.gradle.workers.internal.AbstractWorker.executeWrappedInBuildOperation(AbstractWorker.java:41)
	at org.gradle.workers.internal.NoIsolationWorkerFactory$1.execute(NoIsolationWorkerFactory.java:59)
	at org.gradle.workers.internal.DefaultWorkerExecutor.lambda$submitWork$0(DefaultWorkerExecutor.java:174)
	at org.gradle.internal.work.DefaultConditionalExecutionQueue$ExecutionRunner.runExecution(DefaultConditionalExecutionQueue.java:195)
	at org.gradle.internal.work.DefaultConditionalExecutionQueue$ExecutionRunner.access$700(DefaultConditionalExecutionQueue.java:128)
	at org.gradle.internal.work.DefaultConditionalExecutionQueue$ExecutionRunner$1.run(DefaultConditionalExecutionQueue.java:170)
	at org.gradle.internal.Factories$1.create(Factories.java:31)
	at org.gradle.internal.work.DefaultWorkerLeaseService.withLocks(DefaultWorkerLeaseService.java:267)
	at org.gradle.internal.work.DefaultWorkerLeaseService.runAsWorkerThread(DefaultWorkerLeaseService.java:131)
	at org.gradle.internal.work.DefaultWorkerLeaseService.runAsWorkerThread(DefaultWorkerLeaseService.java:136)
	at org.gradle.internal.work.DefaultConditionalExecutionQueue$ExecutionRunner.runBatch(DefaultConditionalExecutionQueue.java:165)
	at org.gradle.internal.work.DefaultConditionalExecutionQueue$ExecutionRunner.run(DefaultConditionalExecutionQueue.java:134)
	... 2 more


BUILD FAILED in 32s
36 actionable tasks: 36 executed
```
