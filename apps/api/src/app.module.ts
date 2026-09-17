import { Module } from "@nestjs/common";
import { AuditModule } from "./audit/audit.module.js";
import { HealthController } from "./health/health.controller.js";
import { TransactionsModule } from "./transactions/transactions.module.js";

@Module({
  imports: [AuditModule, TransactionsModule],
  controllers: [HealthController]
})
export class AppModule {}
