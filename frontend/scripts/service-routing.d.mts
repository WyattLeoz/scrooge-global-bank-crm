export type ServiceName = 'user-management' | 'client-management';

export declare const SERVICE: Readonly<{
  USER_MANAGEMENT: 'user-management';
  CLIENT_MANAGEMENT: 'client-management';
}>;

export declare const USER_MANAGEMENT_PATH_PREFIXES: readonly string[];
export declare const CLIENT_MANAGEMENT_PATH_PREFIXES: readonly string[];

export declare function classifyServicePath(pathname: string): ServiceName;

export declare function resolveServiceOrigin(
  pathname: string,
  origins: { userManagement: string; clientManagement: string },
): string;
