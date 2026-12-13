import { handler } from '../lib/http.js';
import { verify } from '../lib/relay.js';

export const POST = handler((deps, input) => verify(deps, input));
