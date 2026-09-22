import { CanActivate, ExecutionContext, Injectable, UnauthorizedException } from "@nestjs/common";
import { z } from "zod";
import type { RequestUser } from "./current-user.decorator.js";

const UserIdSchema = z.uuid();

@Injectable()
export class DevUserGuard implements CanActivate {
  canActivate(context: ExecutionContext): boolean {
    const authMode = process.env.AUTH_MODE ?? "dev";
    if (authMode !== "dev") {
      throw new UnauthorizedException("The optional API only supports local development mode");
    }

    const request = context.switchToHttp().getRequest<{
      headers: Record<string, string | string[] | undefined>;
      user?: RequestUser;
    }>();
    const headerValue = request.headers["x-user-id"];
    const candidate = Array.isArray(headerValue) ? headerValue[0] : headerValue;
    const parsed = UserIdSchema.safeParse(candidate ?? process.env.DEV_USER_ID);

    if (!parsed.success) {
      throw new UnauthorizedException("开发模式需要有效的 x-user-id");
    }

    request.user = { id: parsed.data };
    return true;
  }
}
