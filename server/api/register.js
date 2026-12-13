import { clientIp, handler } from '../lib/http.js';
import { register } from '../lib/relay.js';

export const POST = handler((deps, input, request) => register(deps, input, clientIp(request)));
