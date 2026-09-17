import "reflect-metadata";
import { NestFactory } from "@nestjs/core";
import { AppModule } from "./app.module.js";

async function bootstrap(): Promise<void> {
  const authMode = process.env.AUTH_MODE ?? "dev";
  if (process.env.NODE_ENV === "production" && authMode === "dev") {
    throw new Error("AUTH_MODE=dev is forbidden in production");
  }

  const app = await NestFactory.create(AppModule);
  app.setGlobalPrefix("api/v1");
  app.enableCors({
    origin: (process.env.CLIENT_ORIGIN ?? "http://localhost:5173").split(","),
    credentials: true
  });

  const host = process.env.API_HOST ?? "0.0.0.0";
  const port = Number(process.env.API_PORT ?? 3000);
  await app.listen(port, host);
}

void bootstrap();
